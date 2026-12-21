from contextlib import asynccontextmanager
from fastapi import Depends, FastAPI, HTTPException
from .auth import require_user
from .agents import run_agents
from .schemas import AgentRunRequest, AgentRunResponse, PaperOrderResponse
from . import store


@asynccontextmanager
async def lifespan(app: FastAPI):
    store.init_store()
    yield


app = FastAPI(
    title="AI TRADER Agent API",
    version="0.1.0",
    description="Authenticated, explainable market-analysis agents and paper-only execution.",
    lifespan=lifespan,
)


@app.get("/health")
async def health():
    return {"status": "ok", "service": "ai-trader-agent-api", "execution": "paper-only"}


@app.post("/v1/agent-runs", response_model=AgentRunResponse)
async def create_agent_run(payload: AgentRunRequest, user_id: str = Depends(require_user)):
    try:
        result = await run_agents(payload, user_id)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    store.save_run(result)
    return result


@app.get("/v1/agent-runs/{run_id}", response_model=AgentRunResponse)
async def read_agent_run(run_id: str, user_id: str = Depends(require_user)):
    result = store.get_run(run_id, user_id)
    if result is None:
        raise HTTPException(status_code=404, detail="Agent run not found")
    return result


@app.post("/v1/agent-runs/{run_id}/paper-order", response_model=PaperOrderResponse)
async def approve_paper_order(run_id: str, user_id: str = Depends(require_user)):
    result = store.get_run(run_id, user_id)
    if result is None:
        raise HTTPException(status_code=404, detail="Agent run not found")
    try:
        return store.create_paper_order(result)
    except ValueError as exc:
        raise HTTPException(status_code=409, detail=str(exc)) from exc
    except Exception as exc:
        # A duplicate run is rejected by the unique constraint and never creates a second order.
        if "UNIQUE constraint failed" in str(exc):
            raise HTTPException(status_code=409, detail="A paper order already exists for this run") from exc
        raise
