import asyncio
import hashlib
import hmac
import time
from collections.abc import Callable
from dataclasses import dataclass
from enum import StrEnum
from uuid import uuid4

import httpx
from opentelemetry.propagate import inject
from pydantic import BaseModel, Field, ValidationError

from .contracts import AgentError, Caller, Identifier, Input
from .rag import Knowledge
from .telemetry import Telemetry


class Risk(StrEnum):
    READ = "READ"
    PRIVATE_READ = "PRIVATE_READ"
    WRITE = "WRITE"
    RESTRICTED = "RESTRICTED"


class Products(Input):
    category: str | None = None
    q: str | None = None
    brand: str | None = None
    feature: str | None = None
    scenario: str | None = None
    maxPrice: float | None = Field(default=None, ge=0, le=1_000_000, allow_inf_nan=False)
    sku: Identifier | None = None
    inStock: bool | None = None


class Order(Input):
    orderId: Identifier


class ReturnDraft(Order):
    orderItemId: Identifier
    reason: str = Field(min_length=1, max_length=500)


class TicketDraft(Input):
    orderId: Identifier | None = None
    category: str = Field(max_length=30)
    priority: str = Field(max_length=30)
    subject: str = Field(min_length=1, max_length=180)
    summary: str = Field(min_length=1, max_length=1000)
    suggestedReply: str = Field(min_length=1, max_length=1000)
    description: str = Field(min_length=1, max_length=1200)


class Search(Input):
    query: str = Field(min_length=1, max_length=4000)


@dataclass(frozen=True, slots=True)
class Spec:
    description: str
    risk: Risk
    schema: type[BaseModel]
    path: str
    method: str = "GET"
    timeout: float = 3.5
    attempts: int = 2


SPECS = {
    "products": Spec(
        "查询当前上架商品、SKU、价格和库存", Risk.READ, Products, "/internal/products"
    ),
    "orders": Spec("列出当前用户的订单", Risk.PRIVATE_READ, Input, "/internal/orders"),
    "order": Spec("查询当前用户的指定订单", Risk.PRIVATE_READ, Order, "/internal/orders/{orderId}"),
    "logistics": Spec(
        "查询当前用户的物流", Risk.PRIVATE_READ, Order, "/internal/orders/{orderId}/logistics"
    ),
    "policy": Spec("查询当前退货政策", Risk.READ, Input, "/internal/policy"),
    "return_eligibility": Spec(
        "检查退货资格", Risk.PRIVATE_READ, ReturnDraft, "/internal/returns/eligibility", "POST"
    ),
    "knowledge": Spec("检索商品和售后文档", Risk.READ, Search, "", attempts=1),
    "create_return": Spec(
        "提交已确认的售后申请", Risk.WRITE, ReturnDraft, "/internal/returns", "POST", 6, 1
    ),
    "create_ticket": Spec(
        "提交已确认的客服工单", Risk.WRITE, TicketDraft, "/internal/tickets", "POST", 6, 1
    ),
    "manage_products": Spec("修改商城商品", Risk.RESTRICTED, Input, "", attempts=1),
}


class BusinessClient:
    def __init__(self, client: httpx.AsyncClient, secret: str):
        self.client = client
        self.secret = secret

    async def call(self, spec: Spec, params: dict, caller: Caller, extra: dict) -> object:
        path = spec.path.format_map(params)
        is_write = spec.risk == Risk.WRITE
        headers = {
            "X-Internal-Secret": self.secret,
            "Authorization": caller.authorization,
            "X-Trace-Id": caller.trace_id,
            **extra,
        }
        inject(headers)
        for attempt in range(spec.attempts):
            try:
                async with asyncio.timeout(spec.timeout):
                    response = await self.client.request(
                        spec.method,
                        path,
                        headers=headers,
                        params=params if spec.schema is Products else None,
                        json=params if spec.method == "POST" else None,
                        timeout=spec.timeout,
                    )
                if response.status_code >= 500:
                    raise AgentError(
                        "BUSINESS_UNAVAILABLE", "商城服务暂时不可用，请稍后重试。", 503
                    )
                payload = response.json()
                if response.is_error:
                    error = payload.get("error") or {}
                    safe_messages = {
                        401: "登录已过期，请重新登录。",
                        403: "当前账户没有访问权限。",
                        404: "未找到当前账户可访问的记录。",
                        409: "业务状态已变化，请重新查询。",
                        422: "业务参数未通过校验，请重新查询。",
                    }
                    raise AgentError(
                        error.get("code", "BUSINESS_REJECTED"),
                        safe_messages.get(response.status_code, "商城未接受该请求。"),
                        response.status_code,
                    )
                return payload["data"]
            except (httpx.TimeoutException, TimeoutError) as exc:
                error = AgentError("BUSINESS_TIMEOUT", "商城服务响应超时，请稍后重试。", 504)
                error.__cause__ = exc
            except (httpx.RequestError, ValueError, KeyError, AttributeError) as exc:
                error = AgentError("BUSINESS_UNAVAILABLE", "商城服务暂时不可用，请稍后重试。", 503)
                error.__cause__ = exc
            except AgentError as exc:
                if exc.status < 500:
                    raise
                error = exc
            if attempt + 1 < spec.attempts:
                await asyncio.sleep(0.12)
        if is_write:
            error.args = ("商城暂未确认本次提交结果。请使用同一确认按钮重试。",)
        raise error


@dataclass(frozen=True, slots=True)
class Grant:
    tool: str
    user_id: str
    session_id: str
    approval_id: str
    expires: int
    params: dict


@dataclass(slots=True)
class Invocation:
    identity: Caller
    session_id: str
    run_id: str
    emit: Callable[[str, dict], None]
    remaining_calls: int = 12
    grant: Grant | None = None


class ToolManager:
    def __init__(self, java: BusinessClient, knowledge: Knowledge, telemetry: Telemetry):
        self.java = java
        self.knowledge = knowledge
        self.telemetry = telemetry

    async def run(self, name: str, raw: dict, invocation: Invocation) -> object:
        spec = SPECS.get(name)
        if spec is None or spec.risk == Risk.RESTRICTED:
            raise AgentError("TOOL_FORBIDDEN", "当前工具不允许执行。", 403)
        try:
            params = spec.schema.model_validate(raw).model_dump(exclude_none=True)
        except ValidationError as exc:
            raise AgentError("INVALID_TOOL_ARGUMENTS", "业务查询参数无效。", 422) from exc
        if spec.risk != Risk.READ and not invocation.identity.user_id:
            raise AgentError("AUTH_REQUIRED", "请登录后再查询。", 401)
        if invocation.remaining_calls <= 0:
            raise AgentError("TOOL_LIMIT", "本轮查询已达到调用上限。", 429)
        invocation.remaining_calls -= 1
        extra = self._write_headers(name, params, invocation) if spec.risk == Risk.WRITE else {}
        call_id = uuid4().hex
        fields = {"name": name, "toolCallId": call_id}
        invocation.emit("tool_start", fields)
        start = time.monotonic()
        status = "ok"
        try:
            with self.telemetry.span(
                "tool", traceId=invocation.identity.trace_id, runId=invocation.run_id, **fields
            ):
                if name == "knowledge":
                    async with asyncio.timeout(spec.timeout):
                        return await self.knowledge.search(params["query"])
                return await self.java.call(spec, params, invocation.identity, extra)
        except BaseException:
            status = "error"
            raise
        finally:
            invocation.emit(
                "tool_end",
                {
                    **fields,
                    "status": status,
                    "durationMs": round((time.monotonic() - start) * 1000),
                },
            )

    def _write_headers(self, name: str, params: dict, invocation: Invocation) -> dict:
        grant = invocation.grant
        if (
            grant is None
            or grant.tool != name
            or grant.user_id != invocation.identity.user_id
            or grant.session_id != invocation.session_id
            or grant.params != params
            or grant.expires <= int(time.time())
        ):
            raise AgentError("APPROVAL_REQUIRED", "该操作需要当前会话的有效确认。", 403)
        headers = {"Idempotency-Key": grant.approval_id}
        if name == "create_return":
            payload = "\n".join(
                (
                    "return",
                    grant.user_id,
                    params["orderId"],
                    params["orderItemId"],
                    grant.approval_id,
                    str(grant.expires),
                    params["reason"],
                )
            )
            headers["X-Approval-Expires"] = str(grant.expires)
            headers["X-Approval-Proof"] = hmac.new(
                self.java.secret.encode(), payload.encode(), hashlib.sha256
            ).hexdigest()
        return headers
