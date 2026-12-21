import os
import sqlite3
from pathlib import Path
from uuid import uuid4
from datetime import datetime, timezone
from .config import settings
from .schemas import AgentRunResponse, PaperOrderResponse, Side


def _connect() -> sqlite3.Connection:
    path = settings.database_path
    if path != ":memory:":
        Path(path).parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(path, timeout=10)
    conn.row_factory = sqlite3.Row
    return conn


def init_store() -> None:
    with _connect() as conn:
        conn.execute("""
        create table if not exists agent_runs (
          id text primary key, user_id text not null, symbol text not null,
          created_at text not null, payload text not null
        )""")
        conn.execute("""
        create table if not exists paper_orders (
          id text primary key, run_id text not null unique, user_id text not null,
          symbol text not null, side text not null, quantity real not null,
          entry real not null, stop_loss real not null, take_profit real not null,
          status text not null, created_at text not null
        )""")
        conn.execute("create index if not exists idx_runs_user_created on agent_runs(user_id, created_at desc)")
        conn.execute("create index if not exists idx_orders_user_created on paper_orders(user_id, created_at desc)")


def save_run(run: AgentRunResponse) -> None:
    with _connect() as conn:
        conn.execute("insert into agent_runs(id,user_id,symbol,created_at,payload) values(?,?,?,?,?)",
                     (run.id, run.user_id, run.symbol, run.created_at.isoformat(), run.model_dump_json()))


def get_run(run_id: str, user_id: str) -> AgentRunResponse | None:
    with _connect() as conn:
        row = conn.execute("select payload from agent_runs where id=? and user_id=?", (run_id, user_id)).fetchone()
    return AgentRunResponse.model_validate_json(row["payload"]) if row else None


def create_paper_order(run: AgentRunResponse) -> PaperOrderResponse:
    if run.consensus == Side.HOLD or not run.risk.passed or run.stop_loss is None or run.take_profit is None:
        raise ValueError("This agent run is not eligible for paper execution")
    order = PaperOrderResponse(
        id=str(uuid4()), run_id=run.id, user_id=run.user_id, symbol=run.symbol,
        side=run.consensus, quantity=run.risk.quantity, entry=run.entry,
        stop_loss=run.stop_loss, take_profit=run.take_profit,
        status="OPEN_PAPER", created_at=datetime.now(timezone.utc),
    )
    with _connect() as conn:
        conn.execute("""insert into paper_orders
        (id,run_id,user_id,symbol,side,quantity,entry,stop_loss,take_profit,status,created_at)
        values(?,?,?,?,?,?,?,?,?,?,?)""",
        (order.id, order.run_id, order.user_id, order.symbol, order.side.value,
         order.quantity, order.entry, order.stop_loss, order.take_profit,
         order.status, order.created_at.isoformat()))
    return order
