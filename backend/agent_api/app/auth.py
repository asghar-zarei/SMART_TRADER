from dataclasses import dataclass
from fastapi import Header, HTTPException
import httpx
from .config import settings


@dataclass(frozen=True)
class AuthContext:
    user_id: str
    access_token: str


async def require_user(authorization: str | None = Header(default=None)) -> AuthContext:
    """Validate the caller's Supabase access token against Supabase Auth."""
    if not authorization or not authorization.lower().startswith("bearer "):
        raise HTTPException(status_code=401, detail="A Supabase access token is required")
    if not settings.supabase_url or not settings.supabase_publishable_key.get_secret_value():
        raise HTTPException(status_code=503, detail="Supabase authentication is not configured")
    token = authorization.split(" ", 1)[1].strip()
    if not token:
        raise HTTPException(status_code=401, detail="Invalid bearer token")
    try:
        async with httpx.AsyncClient(timeout=settings.request_timeout_seconds) as client:
            response = await client.get(
                settings.supabase_url.rstrip("/") + "/auth/v1/user",
                headers={
                    "apikey": settings.supabase_publishable_key.get_secret_value(),
                    "Authorization": f"Bearer {token}",
                },
            )
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=503, detail="Authentication service unavailable") from exc
    if response.status_code != 200:
        raise HTTPException(status_code=401, detail="Supabase access token is invalid or expired")
    try:
        user_id = response.json().get("id")
    except ValueError as exc:
        raise HTTPException(status_code=401, detail="Invalid authentication response") from exc
    if not user_id:
        raise HTTPException(status_code=401, detail="Authenticated user ID is missing")
    return AuthContext(user_id=str(user_id), access_token=token)
