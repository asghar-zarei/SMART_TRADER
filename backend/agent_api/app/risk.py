from .schemas import RiskCheck, Side


def validate_risk(*, side: Side, entry: float, stop_loss: float | None,
                  take_profit: float | None, balance: float,
                  risk_percent: float) -> RiskCheck:
    risk_amount = balance * risk_percent / 100.0
    if side == Side.HOLD:
        return RiskCheck(passed=False, risk_amount=risk_amount, stop_distance=0,
                         quantity=0, reason="No directional consensus; no order can be created.")
    if stop_loss is None or take_profit is None:
        return RiskCheck(passed=False, risk_amount=risk_amount, stop_distance=0,
                         quantity=0, reason="Stop-loss and take-profit are required.")
    distance = abs(entry - stop_loss)
    if entry <= 0 or distance <= 0:
        return RiskCheck(passed=False, risk_amount=risk_amount, stop_distance=distance,
                         quantity=0, reason="Invalid entry or stop distance.")
    if side == Side.BUY and not (stop_loss < entry < take_profit):
        return RiskCheck(passed=False, risk_amount=risk_amount, stop_distance=distance,
                         quantity=0, reason="BUY levels must satisfy stop < entry < target.")
    if side == Side.SELL and not (take_profit < entry < stop_loss):
        return RiskCheck(passed=False, risk_amount=risk_amount, stop_distance=distance,
                         quantity=0, reason="SELL levels must satisfy target < entry < stop.")
    quantity = risk_amount / distance
    if quantity <= 0 or quantity != quantity or quantity == float("inf"):
        return RiskCheck(passed=False, risk_amount=risk_amount, stop_distance=distance,
                         quantity=0, reason="Position size calculation is not finite.")
    return RiskCheck(passed=True, risk_amount=risk_amount, stop_distance=distance,
                     quantity=quantity, reason="Risk limits passed for paper trading.")
