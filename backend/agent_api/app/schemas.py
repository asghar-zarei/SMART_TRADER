from datetime import datetime
from enum import Enum
from pydantic import BaseModel, Field, ConfigDict


class Side(str, Enum):
    BUY = "BUY"
    SELL = "SELL"
    HOLD = "HOLD"


class Candle(BaseModel):
    model_config = ConfigDict(extra="forbid")
    time: int = Field(gt=0)
    open: float = Field(gt=0, allow_inf_nan=False)
    high: float = Field(gt=0, allow_inf_nan=False)
    low: float = Field(gt=0, allow_inf_nan=False)
    close: float = Field(gt=0, allow_inf_nan=False)


class AgentRunRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    symbol: str = Field(min_length=3, max_length=24, pattern=r"^[A-Za-z0-9._/-]+$")
    timeframe: str = Field(min_length=1, max_length=8)
    candles: list[Candle] = Field(min_length=55, max_length=1000)
    account_balance: float = Field(gt=0, le=100_000_000, allow_inf_nan=False)
    risk_percent: float = Field(gt=0, le=2, allow_inf_nan=False)


class AgentFinding(BaseModel):
    agent: str
    direction: Side
    score: int = Field(ge=-1, le=1)
    rationale: str


class RiskCheck(BaseModel):
    passed: bool
    risk_amount: float
    stop_distance: float
    quantity: float
    reason: str


class AgentRunResponse(BaseModel):
    id: str
    user_id: str
    symbol: str
    timeframe: str
    created_at: datetime
    mode: str
    findings: list[AgentFinding]
    consensus: Side
    confidence: float
    entry: float
    stop_loss: float | None
    take_profit: float | None
    risk: RiskCheck
    explanation: str
    paper_only: bool = True


class PaperOrderResponse(BaseModel):
    id: str
    run_id: str
    user_id: str
    symbol: str
    side: Side
    quantity: float
    entry: float
    stop_loss: float
    take_profit: float
    status: str
    created_at: datetime
    paper_only: bool = True
