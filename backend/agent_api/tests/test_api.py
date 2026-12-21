from fastapi.testclient import TestClient
from app.main import app
from app.auth import require_user
from app import store


def test_health_endpoint():
    with TestClient(app) as client:
        response = client.get("/health")
    assert response.status_code == 200
    assert response.json()["execution"] == "paper-only"


def test_api_requires_supabase_auth():
    with TestClient(app) as client:
        response = client.post("/v1/agent-runs", json={})
    assert response.status_code == 401
