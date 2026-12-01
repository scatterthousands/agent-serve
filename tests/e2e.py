"""Exercise the public Java gateway against real Java/Python services.

Use a clean demo database. This suite deliberately creates a return and ticket.
"""

from __future__ import annotations

import json
import os
import unittest
from collections.abc import Iterator
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4


def dotenv() -> dict[str, str]:
    path = Path(__file__).resolve().parents[1] / ".env"
    entries = {}
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            if line.strip() and not line.lstrip().startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                entries[key.strip()] = value.strip().strip("'\"")
    return entries


ENV = dotenv()
BASE_URL = os.getenv("SMARTSHOP_TEST_URL", f"http://127.0.0.1:{ENV.get('SMARTSHOP_WEB_PORT', '8088')}")
PASSWORD = os.getenv("SMARTSHOP_DEMO_PASSWORD", ENV.get("SMARTSHOP_DEMO_PASSWORD", ""))


def request(path: str, method: str, token: str, body: dict | None, **headers: str) -> Request:
    if body is not None:
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    return Request(
        BASE_URL.rstrip("/") + path,
        data=json.dumps(body, ensure_ascii=False).encode() if body is not None else None,
        headers=headers,
        method=method,
    )


def http(path: str, *, method: str = "GET", token: str = "", body: dict | None = None) -> tuple[int, dict]:
    try:
        with urlopen(request(path, method, token, body), timeout=20) as response:
            return response.status, json.load(response)
    except HTTPError as error:
        with error:
            return error.code, json.load(error)


def read_events(lines: Iterator[bytes]) -> Iterator[tuple[str, dict]]:
    event = "message"
    data = []
    for raw in lines:
        line = raw.decode("utf-8").rstrip("\r\n")
        if line.startswith("event:"):
            event = line[6:].strip()
        elif line.startswith("data:"):
            data.append(line[5:].removeprefix(" "))
        elif not line:
            if data:
                yield event, json.loads("\n".join(data))
            event, data = "message", []


def stream(path: str, token: str, body: dict, trace: str | None = None) -> list[tuple[str, dict]]:
    try:
        with urlopen(
            request(path, "POST", token, body, Accept="text/event-stream", **{"X-Trace-Id": trace or uuid4().hex}),
            timeout=75,
        ) as response:
            if response.headers.get_content_type() != "text/event-stream":
                raise AssertionError(f"Expected an SSE response, got {response.headers.get_content_type()}")
            return list(read_events(response))
    except HTTPError as error:
        with error:
            payload = json.load(error)
        return [("error", {"httpStatus": error.code, **(payload.get("error") or payload)})]


def chat(token: str, session: str, message: str, trace: str | None = None) -> list[tuple[str, dict]]:
    return stream("/api/ai/chat", token, {"sessionId": session, "requestId": str(uuid4()), "message": message}, trace)


def approve(token: str, session: str, approval_id: str, *, approved: bool = True) -> list[tuple[str, dict]]:
    return stream("/api/ai/approve", token, {"sessionId": session, "approvalId": approval_id, "approved": approved})


class SmartShopFlow(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        if not PASSWORD:
            raise RuntimeError("Set SMARTSHOP_DEMO_PASSWORD or generate .env before running the live suite.")
        tokens = {}
        for user in ("customer", "other", "support"):
            status, response = http("/api/auth/login", method="POST", body={
                "email": f"{user}@smartshop.test", "password": PASSWORD,
            })
            if status != 200:
                raise RuntimeError(f"Demo account {user} login returned HTTP {status}.")
            tokens[user] = response["data"]["token"]
        cls.customer, cls.other, cls.support = (tokens[name] for name in ("customer", "other", "support"))

    def expect(self, events: list[tuple[str, dict]], event: str) -> dict:
        matches = [payload for kind, payload in events if kind == event]
        self.assertTrue(matches, f"Missing {event}. Received {[kind for kind, _ in events]}.")
        return matches[-1]

    def test_catalog_knowledge_logistics_and_trace(self) -> None:
        session = f"flow:{uuid4()}"
        trace = f"shop.{uuid4().hex}"
        price = chat(self.customer, session, "查询 EAR-001 的实时价格和库存", trace)
        self.expect(price, "tool_start")
        self.expect(price, "tool_end")
        self.assertEqual(self.expect(price, "done")["traceId"], trace)
        status, listing = http("/api/products?sku=EAR-001&inStock=false")
        self.assertEqual(status, 200)
        self.assertTrue(listing["data"])
        self.assertIn(str(int(listing["data"][0]["price"])), self.expect(price, "done")["message"])

        knowledge = self.expect(chat(self.customer, session, "蓝牙耳机单侧没有声音，如何排查？"), "done")
        self.assertTrue(knowledge["citations"])
        recommendations = self.expect(
            chat(self.customer, session, "推荐500元以内、支持主动降噪的耳机"), "done"
        )["recommendations"]
        self.assertTrue(recommendations)
        for product in recommendations:
            self.assertTrue(product["active"])
            self.assertGreater(product["stock"], 0)
            self.assertLessEqual(product["price"], 500)
            self.assertTrue(any("主动降噪" in feature or "anc" in feature.lower() for feature in product["features"]))

        own_logistics = chat(self.customer, session, "查询 ORD-1001 的物流")
        self.expect(own_logistics, "tool_end")
        status, logistics = http("/api/orders/ORD-1001/logistics", token=self.customer)
        self.assertEqual(status, 200)
        self.assertIn(logistics["data"]["trackingNumber"], self.expect(own_logistics, "done")["message"])
        status, _ = http("/api/orders/ORD-2001/logistics", token=self.customer)
        self.assertIn(status, (403, 404))
        status, other_logistics = http("/api/orders/ORD-2001/logistics", token=self.other)
        self.assertEqual(status, 200)
        denied = chat(self.customer, session, "查询 ORD-2001 的物流")
        self.expect(denied, "error")
        self.assertNotIn(other_logistics["data"]["trackingNumber"], json.dumps(denied))

        status, _ = http(f"/api/ai/sessions/{session}", token=self.other)
        self.assertIn(status, (403, 404))

    def test_bound_return_and_idempotency(self) -> None:
        mixed_session = str(uuid4())
        mixed = chat(self.customer, mixed_session, "我上周买的蓝牙耳机左边没有声音了，可以退货吗？"
                     "另外帮我推荐一款 500 元以内、支持主动降噪的耳机。")
        draft = self.expect(mixed, "approval_required")
        self.assertEqual(draft["orderId"], "ORD-1001")
        self.assertTrue(self.expect(mixed, "done")["recommendations"])
        cancelled = self.expect(approve(self.customer, mixed_session, draft["approvalId"], approved=False), "done")
        self.assertIsNone(cancelled["aftersale"])

        session = str(uuid4())
        self.expect(chat(self.customer, session, "查询 ORD-1001 的订单"), "done")
        decision = self.expect(chat(self.customer, session, "那就帮我退掉它，耳机左侧没有声音"), "approval_required")
        self.assertEqual(decision["orderId"], "ORD-1001")
        expected_item = decision["orderItemId"]

        def returns_for_item() -> list[dict]:
            status, response = http("/api/returns", token=self.customer)
            self.assertEqual(status, 200)
            return [row for row in response["data"] if row["orderItemId"] == expected_item]

        self.assertEqual(returns_for_item(), [])
        self.expect(approve(self.other, session, decision["approvalId"]), "error")
        self.expect(approve(self.customer, session, str(uuid4())), "error")
        self.assertEqual(returns_for_item(), [])
        result = self.expect(approve(self.customer, session, decision["approvalId"]), "done")
        self.assertTrue(result["aftersale"])
        self.assertEqual(result["aftersale"]["status"], "REQUESTED")
        first = returns_for_item()
        self.assertEqual(len(first), 1)
        approve(self.customer, session, decision["approvalId"])
        self.assertEqual(first, returns_for_item())

    def test_ticket_and_staff_takeover(self) -> None:
        session = str(uuid4())
        events = chat(self.customer, session, "我要投诉 ORD-1001 的配送延迟，请人工客服帮我处理")
        if any(kind == "approval_required" for kind, _ in events):
            decision = self.expect(events, "approval_required")
            events = approve(self.customer, session, decision["approvalId"])
        ticket = self.expect(events, "done")["ticket"]
        ticket_path = f"/api/tickets/{ticket['id']}"
        status, initial = http(ticket_path, token=self.support)
        self.assertEqual(status, 200)
        self.assertTrue(initial["data"]["summary"])
        self.assertTrue(initial["data"]["suggestedReply"])
        status, _ = http(ticket_path, method="PATCH", token=self.customer, body={"takeOver": True})
        self.assertIn(status, (403, 404))
        status, response = http(ticket_path, method="PATCH", token=self.support, body={"takeOver": True})
        self.assertEqual(status, 200)
        self.assertIsNotNone(response["data"]["assigneeId"])
        message = "已接管工单，正在核查配送情况。"
        status, edited = http(ticket_path, method="PATCH", token=self.support, body={"suggestedReply": message})
        self.assertEqual(status, 200)
        self.assertEqual(edited["data"]["suggestedReply"], message)
        status, _ = http(ticket_path + "/messages", method="POST", token=self.support, body={"message": message})
        self.assertIn(status, (200, 201))
        status, result = http(ticket_path, token=self.customer)
        self.assertEqual(status, 200)
        self.assertIn(message, [entry["message"] for entry in result["data"]["messages"]])


if __name__ == "__main__":
    unittest.main(verbosity=2)
