import httpx
from .auth import AuthContext
from .config import settings
from .schemas import AgentRunResponse, PaperOrderResponse, Side
from datetime import datetime, timezone
from uuid import uuid4


def _headers(auth: AuthContext, *, representation: bool = False) -> dict[str, str]:
    key = settings.supabase_publishable_key.get_secret_value()
    if not settings.supabase_url or not key:
        raise RuntimeError("Supabase database configuration is missing")
    headers = {
        "apikey": key,
        "Authorization": f"Bearer {auth.access_token}",
        "Content-Type": "application/json",
    }
    if representation:
        headers["Prefer"] = "return=representation"
    return headers


async def save_run(run: AgentRunResponse, auth: AuthContext) -> None:
    if run.user_id != auth.user_id:
        raise PermissionError("Run owner does not match authenticated user")
    body = {
        "id": run.id,
        "user_id": auth.user_id,
        "symbol": run.symbol,
        "timeframe": run.timeframe,
        "created_at": run.created_at.isoformat(),
        "payload": run.model_dump(mode="json"),
    }
    async with httpx.AsyncClient(timeout=settings.request_timeout_seconds) as client:
        response = await client.post(
            settings.supabase_url.rstrip("/") + "/rest/v1/agent_runs",
            headers=_headers(auth),
            json=body,
        )
    response.raise_for_status()


async def get_run(run_id: str, auth: AuthContext) -> AgentRunResponse | None:
    async with httpx.AsyncClient(timeout=settings.request_timeout_seconds) as client:
        response = await client.get(
            settings.supabase_url.rstrip("/") + "/rest/v1/agent_runs",
            headers=_headers(auth),
            params={"id": f"eq.{run_id}", "user_id": f"eq.{auth.user_id}", "select": "payload", "limit": "1"},
        )
    response.raise_for_status()
    rows = response.json()
    if not rows:
        return None
    return AgentRunResponse.model_validate(rows[0]["payload"])


async def create_paper_order(run: AgentRunResponse, auth: AuthContext) -> PaperOrderResponse:
    if run.user_id != auth.user_id:
        raise PermissionError("Run owner does not match authenticated user")
    if run.consensus == Side.HOLD or not run.risk.passed or run.stop_loss is None or run.take_profit is None:
        raise ValueError("This agent run is not eligible for paper execution")
    order = PaperOrderResponse(
        id=str(uuid4()), run_id=run.id, user_id=auth.user_id, symbol=run.symbol,
        side=run.consensus, quantity=run.risk.quantity, entry=run.entry,
        stop_loss=run.stop_loss, take_profit=run.take_profit,
        status="OPEN_PAPER", created_at=datetime.now(timezone.utc),
    )
    body = {
        "id": order.id, "run_id": order.run_id, "user_id": auth.user_id,
        "symbol": order.symbol, "side": order.side.value, "quantity": order.quantity,
        "entry": order.entry, "stop_loss": order.stop_loss,
        "take_profit": order.take_profit, "status": order.status,
        "created_at": order.created_at.isoformat(),
    }
    async with httpx.AsyncClient(timeout=settings.request_timeout_seconds) as client:
        response = await client.post(
            settings.supabase_url.rstrip("/") + "/rest/v1/paper_orders",
            headers=_headers(auth, representation=True),
            json=body,
        )
    if response.status_code == 409:
        raise ValueError("A paper order already exists for this run")
    response.raise_for_status()
    return order
