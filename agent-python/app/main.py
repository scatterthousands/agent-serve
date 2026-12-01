import asyncio
import hashlib
import hmac
import json
import os
import re
import time
from collections.abc import AsyncIterator
from contextlib import AsyncExitStack, asynccontextmanager
from pathlib import Path
from typing import Annotated
from uuid import uuid4
from weakref import WeakValueDictionary

import httpx
from fastapi import Depends, FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, StreamingResponse
from langgraph.checkpoint.postgres.aio import AsyncPostgresSaver
from langgraph.checkpoint.sqlite.aio import AsyncSqliteSaver
from langgraph.types import Command, StateSnapshot
from psycopg import AsyncConnection
from psycopg_pool import AsyncConnectionPool

from .config import Settings
from .context import redact
from .contracts import AgentError, Approval, Caller, Chat, GatewayIdentifier
from .graph import Workflow, public_result
from .model import Model
from .rag import Knowledge
from .telemetry import Telemetry
from .tools import BusinessClient, Invocation, ToolManager

VALID_ID = re.compile(r"^[A-Za-z0-9_-]{1,80}$")
VALID_TRACE_ID = re.compile(r"^[A-Za-z0-9._-]{1,80}$")


def trace_id(request: Request) -> str:
    value = request.headers.get("X-Trace-Id", "")
    return value if VALID_TRACE_ID.fullmatch(value) else uuid4().hex


def authenticate_service(request: Request) -> None:
    supplied = request.headers.get("X-Internal-Secret", "").encode()
    expected = request.app.state.settings.internal_secret.encode()
    if not hmac.compare_digest(supplied, expected):
        raise AgentError("SERVICE_UNAUTHORIZED", "服务认证失败。", 401)


def authenticate(request: Request) -> Caller:
    authenticate_service(request)
    identity = request.headers.get("X-User-Id", "")
    authorization = request.headers.get("Authorization", "")
    if not VALID_ID.fullmatch(identity) or not authorization.startswith("Bearer "):
        raise AgentError("AUTH_REQUIRED", "需要网关提供有效的用户上下文。", 401)
    return Caller(
        identity,
        request.headers.get("X-User-Role", "CUSTOMER"),
        authorization,
        request.state.trace_id,
    )


TrustedCaller = Annotated[Caller, Depends(authenticate)]


class Service:
    def __init__(
        self, graph, settings: Settings, telemetry: Telemetry, lock_pool: AsyncConnectionPool | None
    ):
        self.graph = graph
        self.settings = settings
        self.telemetry = telemetry
        self.lock_pool = lock_pool
        self.locks: WeakValueDictionary[str, asyncio.Lock] = WeakValueDictionary()
        self.active: set[asyncio.Task] = set()

    @staticmethod
    def config(caller: Caller, session_id: str) -> dict:
        thread = hashlib.sha256(f"{caller.user_id}\n{session_id}".encode()).hexdigest()
        return {"configurable": {"thread_id": thread}, "recursion_limit": 18}

    @asynccontextmanager
    async def lock(self, config: dict):
        thread = config["configurable"]["thread_id"]
        if self.lock_pool is None:
            lock = self.locks.setdefault(thread, asyncio.Lock())
            async with lock:
                yield
            return
        key = int.from_bytes(bytes.fromhex(thread[:16]), signed=True, byteorder="big")
        async with self.lock_pool.connection() as conn, conn.transaction():
            await conn.execute("SELECT pg_advisory_xact_lock(%s)", (key,))
            yield

    def stream(self, payload: Chat | Approval, caller: Caller) -> StreamingResponse:
        if len(self.active) >= 64:
            raise AgentError("RUN_LIMIT", "客服服务繁忙，请稍后重试。", 429)
        queue: asyncio.Queue = asyncio.Queue()

        def emit(event: str, data: dict) -> None:
            data = {"traceId": caller.trace_id, "sessionId": payload.sessionId, **data}
            queue.put_nowait((event, data))

        invocation = Invocation(caller, payload.sessionId, uuid4().hex, emit)
        task = asyncio.create_task(self.run(payload, invocation, queue))
        self.active.add(task)
        task.add_done_callback(self.active.discard)

        async def frames() -> AsyncIterator[str]:
            while True:
                try:
                    item = await asyncio.wait_for(queue.get(), 8)
                except TimeoutError:
                    yield ": keepalive\n\n"
                    continue
                if item is None:
                    break
                event, data = item
                content = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
                yield f"event: {event}\ndata: {content}\n\n"

        return StreamingResponse(
            frames(),
            media_type="text/event-stream",
            headers={
                "Cache-Control": "no-cache, no-transform",
                "X-Accel-Buffering": "no",
                "X-Trace-Id": caller.trace_id,
            },
        )

    async def run(self, payload, invocation: Invocation, queue: asyncio.Queue) -> None:
        caller, emit = invocation.identity, invocation.emit
        config = self.config(caller, payload.sessionId)
        base = {
            "runId": invocation.run_id,
            "traceId": caller.trace_id,
            "sessionId": payload.sessionId,
        }
        try:
            with self.telemetry.span("agent_run", traceId=caller.trace_id, runId=invocation.run_id):
                async with asyncio.timeout(self.settings.run_timeout), self.lock(config):
                    snap = await self.graph.aget_state(config)
                    result = await (
                        self.chat(payload, invocation, config, snap)
                        if isinstance(payload, Chat)
                        else self.approve(payload, invocation, config, snap)
                    )
            if result.get("message"):
                text = result["message"]
                for index in range(0, len(text), 36):
                    emit("token", {"text": text[index : index + 36]})
                    await asyncio.sleep(0)
            if result.get("pending"):
                emit("approval_required", result["pending"])
            emit("done", {**base, **result})
        except (AgentError, TimeoutError) as error:
            if isinstance(error, TimeoutError):
                error = AgentError("RUN_TIMEOUT", "客服执行超时，请稍后重试。", 504)
            self.telemetry.log("agent_error", **base, code=error.code, status=error.status)
            emit("error", {**base, "code": error.code, "message": str(error)})
        except Exception as error:  # noqa: BLE001 - isolate detached SSE tasks from the ASGI server.
            self.telemetry.log("agent_error", **base, type=type(error).__name__, code="AGENT_ERROR")
            emit(
                "error",
                {**base, "code": "AGENT_ERROR", "message": "客服服务暂时不可用，请稍后重试。"},
            )
        finally:
            queue.put_nowait(None)

    async def chat(self, payload: Chat, invocation: Invocation, config: dict, snap) -> dict:
        question = redact(payload.message)
        request_id = payload.requestId or uuid4().hex
        state = snap.values
        cached = state.get("results", {}).get(request_id)
        if cached is not None:
            if cached["question"] != question:
                raise AgentError("REQUEST_CONFLICT", "请求编号已绑定到另一条消息。")
            if not cached.get("pending") or state.get("draft", {}).get("expires", 0) > time.time():
                return public_result(cached)
        if state.get("pending"):
            if state["draft"]["expires"] <= time.time():
                expiry = Approval(
                    sessionId=payload.sessionId,
                    approvalId=state["pending"]["approvalId"],
                    approved=False,
                )
                await self.approve(expiry, invocation, config, snap)
                if cached is not None:
                    return public_result((await self.graph.aget_state(config)).values)
            else:
                raise AgentError("APPROVAL_PENDING", "请先确认或取消当前申请。")
        previous_attempt = state.get("requestId") == request_id and cached is None
        if previous_attempt and state.get("question") != question:
            raise AgentError("REQUEST_CONFLICT", "请求编号已绑定到另一条消息。")
        graph_input = (
            None
            if previous_attempt and snap.next
            else {"question": question, "requestId": request_id}
        )
        result = await self.graph.ainvoke(
            graph_input, config, context=invocation, durability="sync"
        )
        return public_result(result)

    async def approve(self, payload: Approval, invocation: Invocation, config: dict, snap) -> dict:
        state = snap.values
        pending = state.get("pending")
        if not pending:
            if state.get("lastApprovalId") == payload.approvalId:
                raise AgentError("APPROVAL_CONSUMED", "该确认已处理，请查看会话记录。")
            raise AgentError("INVALID_APPROVAL", "当前会话没有匹配的待确认申请。", 403)
        if pending["approvalId"] != payload.approvalId:
            raise AgentError("INVALID_APPROVAL", "确认与当前申请不匹配。", 403)
        detailed = await self.graph.aget_state(config, subgraphs=True)
        prior_decision = next(
            (
                task.state.values.get("decision")
                for task in detailed.tasks
                if task.name == f"{pending['kind']}_workflow"
                and isinstance(task.state, StateSnapshot)
            ),
            None,
        )
        if not prior_decision and not detailed.interrupts:
            # A draft can be checkpointed before the review subgraph first runs.
            initialized = await self.graph.ainvoke(
                None, config, context=invocation, durability="sync"
            )
            if not (await self.graph.aget_state(config)).interrupts:
                return public_result(initialized)
        expires = state["draft"]["expires"]
        decision = (
            "expired"
            if expires <= time.time()
            else ("approved" if payload.approved else "declined")
        )
        if prior_decision:
            # The parent can still expose the old interrupt after the child entered execute.
            if not payload.approved and decision != "expired" and prior_decision == "approved":
                raise AgentError("APPROVAL_IN_PROGRESS", "该确认已提交，请重试或查看业务记录。")
            graph_input = None
        else:
            graph_input = Command(resume={"approvalId": payload.approvalId, "decision": decision})
        result = await self.graph.ainvoke(
            graph_input, config, context=invocation, durability="sync"
        )
        return public_result(result)

    async def history(self, session_id: str, caller: Caller) -> dict:
        state = (await self.graph.aget_state(self.config(caller, session_id))).values
        return {
            "sessionId": session_id,
            "messages": state.get("history", []),
            "pending": state.get("pending"),
            "lastOrderId": state.get("lastOrderId"),
        }


def create_app(
    settings: Settings | None = None, *, java_transport=None, model_transport=None
) -> FastAPI:
    @asynccontextmanager
    async def lifespan(application: FastAPI):
        active_settings = settings or Settings.from_env()
        active_settings.validate()
        application.state.settings = active_settings
        telemetry = Telemetry()
        telemetry.log(
            "agent_settings",
            modelMode=active_settings.model_mode,
            modelName=active_settings.model_name,
            keyConfigured=bool(active_settings.model_key),
        )
        async with AsyncExitStack() as resources:
            resources.callback(telemetry.close)
            lock_pool = None
            knowledge_connection = None
            if active_settings.database_url:
                db_url = active_settings.database_url
                checkpointer = await resources.enter_async_context(
                    AsyncPostgresSaver.from_conn_string(db_url)
                )
                lock_pool = await resources.enter_async_context(
                    AsyncConnectionPool(db_url, min_size=0, max_size=8, open=False)
                )
                knowledge_connection = await resources.enter_async_context(
                    await AsyncConnection.connect(db_url, autocommit=True)
                )
            else:
                path = active_settings.sqlite_path
                if path != ":memory:":
                    Path(path).parent.mkdir(parents=True, exist_ok=True)
                checkpointer = await resources.enter_async_context(
                    AsyncSqliteSaver.from_conn_string(path)
                )
            await checkpointer.setup()
            knowledge = Knowledge(
                Path(os.getenv("AGENT_KNOWLEDGE_DIR", Path(__file__).with_name("knowledge"))),
                knowledge_connection,
            )
            await knowledge.setup()
            java = await resources.enter_async_context(
                httpx.AsyncClient(
                    base_url=active_settings.java_url,
                    transport=java_transport,
                    limits=httpx.Limits(max_connections=30, max_keepalive_connections=10),
                    trust_env=False,
                )
            )
            model_client = await resources.enter_async_context(
                httpx.AsyncClient(transport=model_transport)
            )
            tools = ToolManager(
                BusinessClient(java, active_settings.internal_secret), knowledge, telemetry
            )
            graph = Workflow(
                active_settings, tools, Model(active_settings, model_client, telemetry)
            ).compile(checkpointer)
            application.state.service = Service(graph, active_settings, telemetry, lock_pool)
            application.state.ready = True
            try:
                yield
            finally:
                application.state.ready = False
                active = application.state.service.active
                if active:
                    _, pending = await asyncio.wait(active.copy(), timeout=5)
                    for task in pending:
                        task.cancel()
                    await asyncio.gather(*pending, return_exceptions=True)

    application = FastAPI(
        title="SmartShop AI Agent",
        lifespan=lifespan,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
    )

    @application.middleware("http")
    async def correlation(request: Request, call_next):
        request.state.trace_id = trace_id(request)
        response = await call_next(request)
        response.headers["X-Trace-Id"] = request.state.trace_id
        return response

    @application.exception_handler(AgentError)
    async def handle(request: Request, error: AgentError):
        return JSONResponse(
            {
                "error": {"code": error.code, "message": str(error)},
                "traceId": request.state.trace_id,
            },
            status_code=error.status,
        )

    @application.exception_handler(RequestValidationError)
    async def invalid(request: Request, _error: RequestValidationError):
        return await handle(request, AgentError("INVALID_INPUT", "请求参数无效。", 422))

    @application.get("/health")
    async def health():
        return {"status": "ok"}

    @application.get("/ready")
    async def ready():
        return JSONResponse(
            {"status": "ready" if getattr(application.state, "ready", False) else "starting"},
            status_code=200 if getattr(application.state, "ready", False) else 503,
        )

    @application.post("/internal/chat")
    async def chat(payload: Chat, caller: TrustedCaller):
        return application.state.service.stream(payload, caller)

    @application.post("/internal/approve")
    async def approve(payload: Approval, caller: TrustedCaller):
        return application.state.service.stream(payload, caller)

    @application.get("/internal/sessions/{session_id}")
    async def history(session_id: GatewayIdentifier, caller: TrustedCaller):
        return {
            "data": await application.state.service.history(session_id, caller),
            "traceId": caller.trace_id,
        }

    @application.get("/internal/metrics", dependencies=[Depends(authenticate_service)])
    async def metrics(request: Request):
        return {
            "data": dict(application.state.service.telemetry.outcomes),
            "traceId": request.state.trace_id,
        }

    return application


app = create_app()
