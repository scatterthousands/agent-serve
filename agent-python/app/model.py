import json
import re
from urllib.parse import urlsplit

import httpx
from pydantic import BaseModel, ValidationError

from .config import Settings
from .context import SYSTEM_PROMPT, model_context, model_safe
from .contracts import AgentError, Plan
from .telemetry import Telemetry
from .tools import SPECS, Invocation

MODEL_IDENTITY_QUESTION = re.compile(
    r"(?:请问[，,\s]*)?(?:你(?:是|用|用的是|在用|使用|使用的是|基于)"
    r"(?:什么|哪[个种款])\s*(?:大语言|语言|大|ai\s*)?模型"
    r"|你的(?:大语言|语言|大)?模型是什么|你是谁"
    r"|(?:what|which) (?:ai |language )?model (?:are you(?: using)?|do you use))"
    r"[？?。!.！\s]*",
    re.IGNORECASE,
)


def local_plan(message: str, state: dict) -> Plan:
    if MODEL_IDENTITY_QUESTION.fullmatch(message.strip()):
        return Plan(intents=["identity"])
    text = message.lower()
    intents = []
    terms = {
        "return": r"退货|退款|退掉|退了|退回|申请售后|\breturn\b|\brefund\b",
        "ticket": r"投诉|工单|找人工|转人工|人工客服|客服接管|\bcomplain\b|\bticket\b|\bhuman agent\b",
        "logistics": r"物流|快递|包裹|送到|运单|发货|到哪|配送|\btrack|\bshipping\b|\bdelivery\b",
        "recommend": r"推荐|选一|挑一|买一|哪一?款好|性价比|\brecommend|\bsuggest",
        "price": r"多少钱|什么价|价格|售价|库存|有货|\bprice\b|\bstock\b|\bavailable\b",
        "orders": r"订单|\border\b|\bord-[a-z0-9_-]+\b",
    }
    for intent, pattern in terms.items():
        if re.search(pattern, text):
            intents.append(intent)
    if "return" in intents and re.search(r"不(?:要|用|想|需要)退货|无需退货|do not return", text):
        intents.remove("return")
    if "orders" in intents and any(
        intent in intents for intent in ("return", "logistics", "ticket")
    ):
        intents.remove("orders")
    budget = re.search(r"(\d[\d,.]*)\s*(?:元|块|rmb|cny)?\s*(?:以内|以下|之内|预算|左右)", text)
    budget = budget or re.search(
        r"(?:预算|不超过|小于|少于|低于|最多|under|budget|<=)\s*[:：¥￥$]?\s*(\d[\d,.]*)", text
    )
    if budget and "recommend" not in intents:
        intents.append("recommend")
    if (
        not intents
        or re.search(
            r"怎么|如何|原理|方法|配对|没有声音|没声音|降噪是什么意思|how|troubleshoot", text
        )
        and "return" not in intents
        and "price" not in intents
    ):
        intents.append("rag")
    category = next(
        (
            name
            for name, pattern in {
                "headphones": r"耳机|headphone|headset|earbud",
                "keyboard": r"键盘|keyboard",
                "mouse": r"鼠标|\bmouse\b",
                "powerbank": r"充电宝|移动电源|power\s*bank",
            }.items()
            if re.search(pattern, text)
        ),
        None,
    )
    features = [
        name
        for name, pattern in {
            "ANC": r"主动降噪|\banc\b|noise.cancell",
            "Bluetooth": r"蓝牙|bluetooth",
            "USB-C": r"type.c|usb.c",
            "2.4G": r"2\.4g",
            "RGB": r"\brgb\b",
            "PD": r"\bpd\b",
            "Silent": r"静音|silent",
            "Mechanical": r"机械键盘|机械轴|mechanical",
            "Hot-swap": r"热插拔|换轴|hot.swap",
            "Open-ear": r"开放式|open.ear",
            "Wired": r"有线|\bwired\b",
            "Vertical": r"垂直鼠标|vertical",
            "Trackball": r"轨迹球|trackball",
            "Adjustable-DPI": r"可调\s*dpi|灵敏度调整|adjustable.dpi",
            "Wireless": r"无线充电|磁吸|wireless.charging",
        }.items()
        if re.search(pattern, text)
    ]
    capacity = re.search(r"\b(\d{4,5})\s*mah\b", text)
    if category == "powerbank" and capacity:
        features.append(f"{capacity.group(1)}mAh")
    scenario = next(
        (
            term
            for term in ("通勤", "办公", "游戏", "旅行", "运动", "便携", "户外", "学习")
            if term in text
        ),
        None,
    )
    scenario = scenario or next(
        (
            term
            for english, term in {
                "commute": "通勤",
                "gaming": "游戏",
                "office": "办公",
                "travel": "旅行",
                "sports": "运动",
            }.items()
            if english in text
        ),
        None,
    )
    brand_match = re.search(
        r"(?:品牌[为是：:\s]*|brand\s*[:=]?\s*)([\w-]{1,30})", message, re.IGNORECASE
    )
    brand = (
        brand_match.group(1)
        if brand_match
        else next(
            (
                known
                for known, pattern in {
                    "声途": "声途",
                    "键匠": "键匠",
                    "游隼": "游隼",
                    "电友": "电友",
                    "Sony": "sony|索尼",
                    "Bose": "bose|博士耳机",
                    "SoundWave": "soundwave",
                    "QuietBeat": "quietbeat",
                    "CloudTone": "cloudtone",
                    "KeyForge": "keyforge",
                    "DeskFlow": "deskflow",
                    "TypeBloom": "typebloom",
                    "SwiftClick": "swiftclick",
                    "GlideLab": "glidelab",
                    "VoltNest": "voltnest",
                    "ChargeCraft": "chargecraft",
                    "RoadCharge": "roadcharge",
                }.items()
                if re.search(pattern, text)
            ),
            None,
        )
    )
    sku = re.search(r"\b(?:EAR|KEY|MOU|PWR|PB)-\d+\b", message, re.IGNORECASE)
    order = re.search(r"\bORD-[A-Za-z0-9_-]+\b", message, re.IGNORECASE)
    item = re.search(r"\bITEM-[A-Za-z0-9_-]+\b", message, re.IGNORECASE)
    query = None
    quoted = re.search(r"[「『“\"]([^」』”\"]{2,100})[」』”\"]", message)
    if quoted:
        query = quoted.group(1)
    elif "price" in intents and not sku:
        model_name = re.search(r"\b[A-Za-z][A-Za-z0-9-]*(?: +[A-Za-z0-9][A-Za-z0-9-]*)+\b", message)
        model_code = re.search(r"(?<![A-Za-z0-9])[A-Z]{1,5}[ -]?\d{1,4}(?![A-Za-z0-9])", message)
        if model_name and re.search(r"多少钱|价格|售价|库存|有货", message):
            query = model_name.group()
        elif model_code:
            query = model_code.group()
    if not sku and "price" in intents and re.search(r"刚才|上一款|那款|这个|that one", text):
        products = state.get("lastProducts", [])
        if len(products) == 1:
            sku = re.match(r".+", products[0]["sku"])
    maximum = None
    if budget:
        try:
            maximum = min(float(budget.group(1).replace(",", "")), 1_000_000)
        except ValueError:
            pass
    return Plan(
        intents=intents,
        category=category,
        maxPrice=maximum,
        strictPrice=bool(re.search(r"(?:小于|少于|低于|\bunder)\s*[:：¥￥$]?\s*\d", text)),
        brand=brand,
        feature=",".join(features) or None,
        scenario=scenario,
        sku=sku.group().upper() if sku else None,
        query=query,
        orderId=order.group().upper() if order else None,
        orderItemId=item.group().upper() if item else None,
    )


def function(name: str, description: str, schema: type[BaseModel]) -> dict:
    return {
        "type": "function",
        "function": {
            "name": name,
            "description": description,
            "parameters": schema.model_json_schema(),
        },
    }


class Model:
    def __init__(self, settings: Settings, client: httpx.AsyncClient, telemetry: Telemetry):
        self.settings = settings
        self.client = client
        self.telemetry = telemetry

    async def _call(
        self,
        invocation: Invocation,
        messages: list[dict],
        functions: list[dict],
        forced: str | None = None,
    ) -> dict:
        fields = {"traceId": invocation.identity.trace_id, "runId": invocation.run_id}
        url = self.settings.model_base_url.rstrip("/") + "/chat/completions"
        options = {
            "model": self.settings.model_name,
            "messages": messages,
            "tools": functions,
        }
        if forced:
            options["tool_choice"] = {"type": "function", "function": {"name": forced}}
        try:
            with self.telemetry.span("model", **fields):
                if urlsplit(url).hostname == "api.deepseek.com":
                    # DeepSeek rejects named tool choices in its default thinking mode.
                    options["thinking"] = {"type": "disabled"}
                else:
                    options["parallel_tool_calls"] = False
                response = await self.client.post(
                    url,
                    headers={"Authorization": f"Bearer {self.settings.model_key}"},
                    json=options,
                    timeout=12,
                )
                response.raise_for_status()
                body = response.json()
                usage = body.get("usage") or {}
                self.telemetry.log(
                    "model_usage",
                    **fields,
                    promptTokens=usage.get("prompt_tokens"),
                    completionTokens=usage.get("completion_tokens"),
                )
                return body["choices"][0]["message"]
        except (httpx.HTTPError, ValueError, KeyError, IndexError) as exc:
            self.telemetry.log(
                "model_unavailable",
                **fields,
                reason=type(exc).__name__,
                httpStatus=exc.response.status_code
                if isinstance(exc, httpx.HTTPStatusError)
                else None,
            )
            raise AgentError("MODEL_UNAVAILABLE", "模型暂时无法完成本轮查询。", 503) from exc

    async def plan(self, state: dict, invocation: Invocation) -> Plan:
        local = local_plan(state["question"], state)
        if self.settings.model_mode == "fake" or local.intents == ["identity"]:
            return local
        context = model_context(state)
        # Historical order IDs are useful only to the deterministic referent resolver.
        context.pop("lastOrderId", None)
        messages = [
            {
                "role": "system",
                "content": SYSTEM_PROMPT + "规划本轮意图和只读筛选条件，支持多个意图。"
                "orderId、orderItemId 和 sku 字段只填写用户本轮原样提供的编号。若不清楚则使用空意图。",
            },
            {
                "role": "user",
                "content": json.dumps(
                    {"question": model_safe(state["question"]), **context}, ensure_ascii=False
                ),
            },
        ]
        name = "route_request"
        try:
            reply = await self._call(
                invocation, messages, [function(name, "识别客服请求和筛选条件", Plan)], name
            )
            model_result = (reply.get("tool_calls") or [])[0]["function"]
            if model_result.get("name") != name:
                return local
            routed = Plan.model_validate_json(model_result["arguments"])
            # Identity questions and requests for a write draft require a local match.
            local_only = {"return", "ticket", "identity"}
            intents = set(local.intents) | (set(routed.intents) - local_only)
            values = routed.model_dump()
            values.update(local.model_dump(exclude_none=True, exclude={"intents"}))
            values.update(
                intents=sorted(intents), orderId=local.orderId, orderItemId=local.orderItemId
            )
            return Plan.model_validate(values)
        except (AgentError, KeyError, IndexError, TypeError, ValidationError):
            return local

    async def react(
        self, question: str, observation: list[dict], invocation: Invocation
    ) -> tuple[str, dict] | None:
        if self.settings.model_mode != "openai":
            return None
        allowed = ("products", "knowledge")
        tools = [function(name, SPECS[name].description, SPECS[name].schema) for name in allowed]
        messages = [
            {
                "role": "system",
                "content": SYSTEM_PROMPT + "如果需要新的证据，调用一个只读工具。"
                "已有证据充分或无法回答时结束。禁止生成最终业务回答。",
            },
            {
                "role": "user",
                "content": json.dumps(
                    {"question": model_safe(question), "observations": observation},
                    ensure_ascii=False,
                ),
            },
        ]
        try:
            reply = await self._call(invocation, messages, tools)
            calls = reply.get("tool_calls") or []
            if calls:
                selected = calls[0]["function"]
                if selected["name"] in allowed:
                    return selected["name"], json.loads(selected["arguments"])
        except (AgentError, KeyError, ValueError, TypeError):
            pass
        return None
