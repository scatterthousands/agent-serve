from dataclasses import dataclass
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, StringConstraints

Identifier = Annotated[str, StringConstraints(pattern=r"^[A-Za-z0-9_-]{1,80}$")]
GatewayIdentifier = Annotated[str, StringConstraints(pattern=r"^[A-Za-z0-9._:-]{1,80}$")]
Text = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=4000)]


class Input(BaseModel):
    model_config = ConfigDict(extra="forbid")


class Chat(Input):
    sessionId: GatewayIdentifier
    message: Text
    requestId: GatewayIdentifier | None = None


class Approval(Input):
    sessionId: GatewayIdentifier
    approvalId: GatewayIdentifier
    approved: Annotated[bool, Field(strict=True)]


class Plan(Input):
    intents: list[
        Literal["recommend", "price", "orders", "logistics", "return", "ticket", "rag", "identity"]
    ]
    category: Literal["headphones", "keyboard", "mouse", "powerbank"] | None = None
    maxPrice: Annotated[float, Field(ge=0, le=1_000_000, allow_inf_nan=False)] | None = None
    strictPrice: bool = False
    brand: Annotated[str, Field(max_length=60)] | None = None
    feature: Annotated[str, Field(max_length=80)] | None = None
    scenario: Annotated[str, Field(max_length=80)] | None = None
    sku: Identifier | None = None
    orderId: Identifier | None = None
    orderItemId: Identifier | None = None
    query: Annotated[str, Field(max_length=100)] | None = None


@dataclass(frozen=True, slots=True)
class Caller:
    user_id: str
    role: str
    authorization: str
    trace_id: str


class AgentError(Exception):
    def __init__(self, code: str, message: str, status: int = 409):
        super().__init__(message)
        self.code = code
        self.status = status
