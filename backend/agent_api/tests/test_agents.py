import pytest
from app.agents import run_agents, validate_candles
from app.risk import validate_risk
from app.schemas import AgentRunRequest, Side


def sample_request():
    bars = []
    price = 100.0
    for i in range(80):
        open_price = price
        price += 0.18
        bars.append({"time": 1_700_000_000 + i * 300, "open": open_price,
                     "high": price + 0.25, "low": open_price - 0.15, "close": price})
    return AgentRunRequest(symbol="EURUSD", timeframe="M5", candles=bars,
                           account_balance=10000, risk_percent=0.5)


@pytest.mark.asyncio
async def test_agents_return_explainable_paper_only_result(monkeypatch):
    from app import agents

    async def no_llm(*args):
        return None

    monkeypatch.setattr(agents, "_llm_consensus", no_llm)
    result = await run_agents(sample_request(), "user-1")
    assert result.paper_only is True
    assert len(result.findings) == 3
    assert result.mode == "local_consensus"
    assert result.user_id == "user-1"


def test_reject_duplicate_or_unsorted_timestamps():
    request = sample_request()
    request.candles[10].time = request.candles[9].time
    with pytest.raises(ValueError, match="unique and ascending"):
        validate_candles(request)


def test_risk_sizing_is_bounded_by_configured_risk_amount():
    risk = validate_risk(side=Side.BUY, entry=1.1, stop_loss=1.09,
                         take_profit=1.115, balance=10000, risk_percent=0.5)
    assert risk.passed
    assert risk.quantity * risk.stop_distance == pytest.approx(50)


def test_hold_never_passes_for_execution():
    risk = validate_risk(side=Side.HOLD, entry=1.1, stop_loss=None,
                         take_profit=None, balance=10000, risk_percent=0.5)
    assert not risk.passed
    assert risk.quantity == 0
