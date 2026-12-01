import re
import secrets
import time
from datetime import UTC, datetime
from typing import Any, TypedDict

from langgraph.graph import END, START, StateGraph
from langgraph.runtime import Runtime
from langgraph.types import interrupt

from .config import Settings
from .context import append_history, now_iso, redact
from .contracts import AgentError, Plan
from .model import Model, local_plan
from .tools import Grant, Invocation, ToolManager


class State(TypedDict, total=False):
    question: str
    requestId: str
    lastOrderId: str | None
    lastProducts: list[dict]
    history: list[dict]
    summary: str
    plan: dict
    message: str
    recommendations: list[dict]
    citations: list[dict]
    pending: dict | None
    draft: dict | None
    decision: str | None
    lastApprovalId: str | None
    aftersale: dict | None
    ticket: dict | None
    results: dict[str, dict]


RESULT_FIELDS = ("message", "recommendations", "citations", "pending", "aftersale", "ticket")


def public_result(state: dict) -> dict:
    return {
        key: state.get(key, [] if key in {"recommendations", "citations"} else None)
        for key in RESULT_FIELDS
    }


def assistant_turn(state: dict) -> dict:
    return {
        "role": "assistant",
        "content": state["message"],
        "createdAt": now_iso(),
        **{key: state[key] for key in RESULT_FIELDS[1:] if state.get(key) and key != "pending"},
    }


def append_result(state: dict, data: dict | None = None) -> dict:
    merged = {**state, **(data or {})}
    results = dict(merged.get("results", {}))
    results[state["requestId"]] = {"question": state["question"], **public_result(merged)}
    return {"results": dict(list(results.items())[-60:])}


CATEGORY_WORDS = {
    "headphones": ("耳机", "headphone", "earbud", "headset"),
    "keyboard": ("键盘", "keyboard"),
    "mouse": ("鼠标", "mouse"),
    "powerbank": ("充电宝", "移动电源", "power bank"),
}
CATEGORY_PREFIX = {"headphones": "EAR-", "keyboard": "KEY-", "mouse": "MOU-", "powerbank": "PWR-"}


def matching_item(item: dict, plan: Plan) -> bool:
    sku = item.get("sku", "")
    name = item.get("name", "").lower()
    return (
        (not plan.sku or sku == plan.sku)
        and (not plan.orderItemId or item.get("id") == plan.orderItemId)
        and (
            not plan.category
            or any(word in name for word in CATEGORY_WORDS[plan.category])
            or sku.startswith(CATEGORY_PREFIX[plan.category])
        )
    )


def normalize(value: str) -> str:
    return re.sub(r"[\s_-]", "", value.casefold())


def product_match(product: dict, plan: Plan, require_stock: bool) -> bool:
    features = {normalize(feature) for feature in product.get("features", [])}
    features.update({"anc"} if "主动降噪" in features else set())
    requirements = {normalize(feature) for feature in (plan.feature or "").split(",") if feature}
    requirements = {"anc" if feature == "主动降噪" else feature for feature in requirements}
    return (
        product.get("active") is True
        and (not require_stock or product["stock"] > 0)
        and (
            plan.maxPrice is None
            or float(product["price"]) < plan.maxPrice
            or not plan.strictPrice
            and float(product["price"]) == plan.maxPrice
        )
        and (not plan.category or product.get("category") == plan.category)
        and (not plan.sku or product.get("sku") == plan.sku)
        and (not plan.brand or normalize(plan.brand) in normalize(product.get("brand", "")))
        and (
            not plan.scenario
            or any(
                normalize(plan.scenario) in normalize(scenario)
                for scenario in product.get("scenarios", [])
            )
        )
        and (not require_stock or requirements <= features)
    )


class Workflow:
    def __init__(self, settings: Settings, tools: ToolManager, model: Model):
        self.settings = settings
        self.tools = tools
        self.model = model

    def compile(self, checkpointer):
        graph = StateGraph(State, context_schema=Invocation)
        graph.add_node("plan", self.plan)
        graph.add_node("consult", self.consult)
        graph.add_node("return_workflow", self.action_graph("return"))
        graph.add_node("ticket_workflow", self.action_graph("ticket"))
        graph.add_edge(START, "plan")
        graph.add_edge("plan", "consult")
        graph.add_conditional_edges(
            "consult",
            lambda state: state["pending"]["kind"] if state.get("pending") else "finished",
            {"return": "return_workflow", "ticket": "ticket_workflow", "finished": END},
        )
        graph.add_edge("return_workflow", END)
        graph.add_edge("ticket_workflow", END)
        return graph.compile(checkpointer=checkpointer)

    def action_graph(self, kind: str):
        graph = StateGraph(State, context_schema=Invocation)
        graph.add_node("review", self.review)

        async def execute(state: State, runtime: Runtime[Invocation]) -> dict:
            return await self.execute(kind, state, runtime.context)

        graph.add_node("execute", execute)
        graph.add_edge(START, "review")
        graph.add_edge("review", "execute")
        graph.add_edge("execute", END)
        return graph.compile()

    async def plan(self, state: State, runtime: Runtime[Invocation]) -> dict:
        plan = await self.model.plan(state, runtime.context)
        return {
            "plan": plan.model_dump(),
            "pending": None,
            "draft": None,
            "aftersale": None,
            "ticket": None,
            "decision": None,
            "recommendations": [],
            "citations": [],
        }

    async def consult(self, state: State, runtime: Runtime[Invocation]) -> dict:
        invocation = runtime.context
        plan = Plan.model_validate(state["plan"])
        question = state["question"]
        replies = []
        recommendations = []
        citations = []
        last_order = state.get("lastOrderId")
        changes: dict[str, Any] = {}
        if "identity" in plan.intents:
            mode = (
                f"当前配置的模型是 {self.settings.model_name}，用于识别意图和选择查询工具。"
                if self.settings.model_mode == "openai"
                else "当前使用本地规则模式处理客服请求。"
            )
            replies.append(f"我是 SmartShop 智能客服。{mode}")
        product_plan = return_plan = plan
        if {"recommend", "return"} <= set(plan.intents):
            clauses = re.split(
                r"另外|此外|同时(?:帮我)?|\balso\b", question, maxsplit=1, flags=re.IGNORECASE
            )
            if len(clauses) == 2:
                first, second = (local_plan(clause, state) for clause in clauses)
                if "return" in first.intents and "recommend" in second.intents:
                    return_plan, product_plan = first, second
                elif "return" in second.intents and "recommend" in first.intents:
                    return_plan, product_plan = second, first
        if "recommend" in plan.intents or "price" in plan.intents:
            recommendations, response = await self.products(product_plan, invocation)
            replies.append(response)
            changes["lastProducts"] = [
                {key: item[key] for key in ("sku", "name")} for item in recommendations
            ]
        if "orders" in plan.intents or "logistics" in plan.intents:
            response, observed = await self.read_order(plan, state, invocation)
            replies.append(response)
            last_order = observed
        if "rag" in plan.intents:
            citations = await self.tools.run("knowledge", {"query": question[:4000]}, invocation)
            if not citations and "return" not in plan.intents:
                citations, observed_products = await self.react(question, plan, invocation)
                if observed_products and not recommendations:
                    recommendations = observed_products
                    changes["lastProducts"] = [
                        {key: item[key] for key in ("sku", "name")} for item in recommendations
                    ]
                    replies.append(self.product_summary(recommendations, False))
            if citations:
                replies.append(
                    "\n".join(f"{match['title']}：{match['excerpt']}" for match in citations)
                )
            elif not replies:
                replies.append("知识库暂时没有足够资料。请补充商品 SKU 或具体问题。")
        if "return" in plan.intents:
            response, observed, draft = await self.prepare_return(return_plan, state, invocation)
            replies.append(response)
            last_order = observed or last_order
            if draft:
                changes.update(self.draft("return", draft))
        if "ticket" in plan.intents and not changes.get("pending"):
            draft = await self.prepare_ticket(question, plan, last_order, invocation)
            changes.update(self.draft("ticket", draft))
            replies.append(
                f"已整理工单草稿，建议优先级 {draft['priority']}。摘要：{draft['summary']}。请确认是否提交。"
            )
        changes.update(
            lastOrderId=last_order,
            recommendations=recommendations,
            citations=citations,
            message="\n\n".join(replies) or "请提供商品名称、订单号或需要处理的问题。",
        )
        merged = {**state, **changes}
        changes.update(
            append_history(
                state,
                [
                    {"role": "user", "content": question, "createdAt": now_iso()},
                    assistant_turn(merged),
                ],
            )
        )
        changes.update(append_result(state, changes))
        return changes

    async def products(self, plan: Plan, invocation: Invocation) -> tuple[list[dict], str]:
        recommend = "recommend" in plan.intents
        args = {
            key: value
            for key, value in plan.model_dump(exclude_none=True).items()
            if key in {"category", "brand", "scenario", "maxPrice", "sku"}
        }
        if plan.query:
            args["q"] = plan.query
        if plan.feature and recommend:
            args["feature"] = plan.feature.split(",")[0]
        args["inStock"] = recommend
        products = await self.tools.run("products", args, invocation)
        eligible = [item for item in products if product_match(item, plan, recommend)]
        eligible.sort(key=lambda item: (float(item["price"]), -item["stock"], item["sku"]))
        products = eligible[:4]
        if not products:
            return [], "当前没有找到符合条件的上架商品。"
        return products, self.product_summary(products, recommend)

    @staticmethod
    def product_summary(products: list[dict], recommend: bool) -> str:
        lines = []
        for item in products:
            features = "、".join(item.get("features", []))
            lines.append(
                f"{item['name']}（{item['sku']}），¥{item['price']}，当前库存 {item['stock']} 件。"
                + (f"功能：{features}。" if recommend and features else "")
            )
        return "\n".join(lines)

    async def react(
        self, question: str, plan: Plan, invocation: Invocation
    ) -> tuple[list[dict], list[dict]]:
        observations = []
        products = []
        for _ in range(2):
            choice = await self.model.react(question, observations, invocation)
            if choice is None:
                break
            name, args = choice
            try:
                result = await self.tools.run(name, args, invocation)
            except AgentError:
                break
            if name == "knowledge" and result:
                return result, products
            if name == "products":
                products = [item for item in result if product_match(item, plan, False)][:4]
            # Only identifiers go back to the planner. Retrieved prose stays in the answer path.
            observations.append(
                {
                    "tool": name,
                    "matchCount": len(result),
                    "skus": [item["sku"] for item in result[:4] if "sku" in item],
                }
            )
        return [], products

    @staticmethod
    def order_reference(plan: Plan, state: State) -> str | None:
        if plan.orderId:
            return plan.orderId
        if re.search(
            r"那个|刚才|上一个|那就|退掉它|它|that|previous|same", state["question"], re.IGNORECASE
        ):
            return state.get("lastOrderId")
        return None

    async def read_order(
        self, plan: Plan, state: State, invocation: Invocation
    ) -> tuple[str, str | None]:
        order_id = self.order_reference(plan, state)
        if not order_id:
            orders = await self.tools.run("orders", {}, invocation)
            if not orders:
                return "当前账户没有订单。", None
            if len(orders) == 1:
                order_id = orders[0]["id"]
            else:
                available = "、".join(f"{item['id']}（{item['status']}）" for item in orders[:10])
                prefix = (
                    "请提供需要查询物流的订单号。" if "logistics" in plan.intents else "当前订单："
                )
                return prefix + available, None
        if "logistics" in plan.intents:
            shipment = await self.tools.run("logistics", {"orderId": order_id}, invocation)
            events = "；".join(
                f"{item['at']} {item['description']}" for item in shipment.get("events", [])
            )
            return (
                (
                    f"订单 {order_id} 的物流状态为 {shipment['status']}，承运商 {shipment['carrier']}，"
                    f"单号 {shipment['trackingNumber']}。{events}"
                ),
                order_id,
            )
        order = await self.tools.run("order", {"orderId": order_id}, invocation)
        items = "、".join(f"{item['name']} × {item['quantity']}" for item in order.get("items", []))
        return f"订单 {order_id} 的状态为 {order['status']}，商品：{items}。", order_id

    async def prepare_return(
        self, plan: Plan, state: State, invocation: Invocation
    ) -> tuple[str, str | None, dict | None]:
        policy = await self.tools.run("policy", {}, invocation)
        question = state["question"]
        if (
            re.search(r"退货政策|退换货规则|return policy", question, re.IGNORECASE)
            and not plan.orderId
        ):
            return policy["description"], None, None
        order_id = self.order_reference(plan, state)
        orders = (
            [await self.tools.run("order", {"orderId": order_id}, invocation)]
            if order_id
            else (await self.tools.run("orders", {}, invocation))
        )
        candidates = [
            (order, item)
            for order in orders
            for item in order.get("items", [])
            if matching_item(item, plan)
        ]
        if len(candidates) != 1:
            options = "、".join(
                f"{order['id']} / {item['id']}（{item['name']}）" for order, item in candidates[:10]
            )
            message = (
                "请指定退货订单号及商品明细编号。" if candidates else "未找到符合条件的订单商品。"
            )
            return message + options, order_id, None
        order, item = candidates[0]
        reason = re.split(r"[？?。]|另外|同时帮我", redact(question), maxsplit=1)[0].strip()[:500]
        draft = {
            "orderId": order["id"],
            "orderItemId": item["id"],
            "reason": reason or "顾客申请退货",
        }
        eligibility = await self.tools.run("return_eligibility", draft, invocation)
        if not eligibility["eligible"]:
            return f"当前无法提交退货申请：{eligibility['reason']}", order["id"], None
        return (
            f"已准备订单 {order['id']} 中 {item['name']} 的退货申请。请确认是否提交。",
            order["id"],
            draft,
        )

    async def prepare_ticket(
        self, question: str, plan: Plan, last_order: str | None, invocation: Invocation
    ) -> dict:
        order_id = plan.orderId or (
            last_order if re.search(r"刚才|那个|上一个|that", question, re.IGNORECASE) else None
        )
        if order_id:
            order = await self.tools.run("order", {"orderId": order_id}, invocation)
            order_id = order["id"]
        text = redact(question)
        if re.search(r"物流|快递|包裹|delivery|shipping", text, re.IGNORECASE):
            category, suggestion = "LOGISTICS", "我会核实运输节点和异常记录，并告知您处理进度。"
        elif re.search(r"坏|故障|没声音|broken|defect", text, re.IGNORECASE):
            category, suggestion = "QUALITY", "我会核实商品故障和售后资格，请保留商品与配件。"
        elif re.search(r"售后|退[货款]|return|refund", text, re.IGNORECASE):
            category, suggestion = "AFTERSALE", "我会查看售后记录并说明当前进度。"
        else:
            category, suggestion = "COMPLAINT", "我已收到您的反馈，会核实问题并给出下一步处理意见。"
        priority = (
            "HIGH"
            if re.search(r"丢失|多次|严重|紧急|lost|urgent", text, re.IGNORECASE)
            else "NORMAL"
        )
        summary = f"顾客请求人工处理：{text[:450]}" + (f"。关联订单 {order_id}" if order_id else "")
        return {
            "orderId": order_id,
            "description": text[:1200],
            "summary": summary,
            "subject": f"{category} · {text[:90]}",
            "category": category,
            "priority": priority,
            "suggestedReply": suggestion,
        }

    def draft(self, kind: str, args: dict) -> dict:
        now = int(time.time())
        expires = now + self.settings.approval_ttl
        pending = {
            "approvalId": secrets.token_urlsafe(24),
            "kind": kind,
            "orderId": args.get("orderId"),
            "orderItemId": args.get("orderItemId"),
            "reason": args.get("reason", args.get("summary")),
            "expiresAt": datetime.fromtimestamp(expires, UTC).isoformat(),
            "description": "确认提交退货申请" if kind == "return" else "确认提交人工客服工单",
        }
        return {"pending": pending, "draft": {"params": args, "expires": expires}}

    @staticmethod
    def review(state: State) -> dict:
        decision = interrupt(state["pending"])
        if decision["approvalId"] != state["pending"]["approvalId"]:
            raise AgentError("INVALID_APPROVAL", "确认与当前申请不匹配。", 403)
        return {"decision": decision["decision"]}

    async def execute(self, kind: str, state: State, invocation: Invocation) -> dict:
        pending = state["pending"]
        draft = state["draft"]
        data: dict[str, Any] = {
            "pending": None,
            "draft": None,
            "lastApprovalId": pending["approvalId"],
            "recommendations": [],
            "citations": [],
        }
        if state["decision"] == "expired" or (
            state["decision"] == "approved" and draft["expires"] <= time.time()
        ):
            data["message"] = "确认已过期，请重新开始申请。"
            invocation.emit(
                "error",
                {
                    "code": "APPROVAL_EXPIRED",
                    "message": data["message"],
                    "traceId": invocation.identity.trace_id,
                },
            )
        elif state["decision"] == "declined":
            data["message"] = "已取消本次申请。"
        else:
            tool = "create_return" if kind == "return" else "create_ticket"
            args = {key: value for key, value in draft["params"].items() if value is not None}
            invocation.grant = Grant(
                tool,
                invocation.identity.user_id,
                invocation.session_id,
                pending["approvalId"],
                draft["expires"],
                args,
            )
            try:
                item = await self.tools.run(tool, args, invocation)
                data["aftersale" if kind == "return" else "ticket"] = item
                data["message"] = (
                    f"退货申请 {item['id']} 已提交，当前状态 {item['status']}，等待客服处理。"
                    if kind == "return"
                    else f"工单 {item['id']} 已提交，客服可接管处理。"
                )
            except AgentError as error:
                if error.status >= 500 or error.status == 401:
                    raise
                data["message"] = str(error)
                invocation.emit(
                    "error",
                    {
                        "code": error.code,
                        "message": str(error),
                        "traceId": invocation.identity.trace_id,
                    },
                )
            finally:
                invocation.grant = None
        data.update(append_history(state, [assistant_turn({**state, **data})]))
        data.update(append_result(state, data))
        return data
