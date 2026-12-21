from fastapi import Depends, FastAPI, HTTPException
import httpx
from .auth import AuthContext, require_user
from .agents import run_agents
from .schemas import AgentRunRequest, AgentRunResponse, PaperOrderResponse
from . import store


app = FastAPI(
    title="AI TRADER Agent API",
    version="0.2.0",
    description="Authenticated, explainable market-analysis agents and paper-only execution.",
)


@app.get("/health")
async def health():
    return {"status": "ok", "service": "ai-trader-agent-api", "execution": "paper-only"}


@app.post("/v1/agent-runs", response_model=AgentRunResponse)
async def create_agent_run(payload: AgentRunRequest, auth: AuthContext = Depends(require_user)):
    try:
        result = await run_agents(payload, auth.user_id)
        await store.save_run(result, auth)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    except (httpx.HTTPError, RuntimeError) as exc:
        raise HTTPException(status_code=503, detail="Could not persist agent run to Supabase") from exc
    return result


@app.get("/v1/agent-runs/{run_id}", response_model=AgentRunResponse)
async def read_agent_run(run_id: str, auth: AuthContext = Depends(require_user)):
    try:
        result = await store.get_run(run_id, auth)
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=503, detail="Could not read agent run from Supabase") from exc
    if result is None:
        raise HTTPException(status_code=404, detail="Agent run not found")
    return result


@app.post("/v1/agent-runs/{run_id}/paper-order", response_model=PaperOrderResponse)
async def approve_paper_order(run_id: str, auth: AuthContext = Depends(require_user)):
    try:
        result = await store.get_run(run_id, auth)
        if result is None:
            raise HTTPException(status_code=404, detail="Agent run not found")
        return await store.create_paper_order(result, auth)
    except ValueError as exc:
        raise HTTPException(status_code=409, detail=str(exc)) from exc
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=503, detail="Could not create paper order in Supabase") from exc
