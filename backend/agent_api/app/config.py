from pydantic import SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_prefix="AI_TRADER_", extra="ignore")

    supabase_url: str = ""
    supabase_publishable_key: SecretStr = SecretStr("")
    database_path: str = "data/ai_trader.db"
    ai_provider_base_url: str = ""
    ai_provider_api_key: SecretStr = SecretStr("")
    ai_model: str = ""
    request_timeout_seconds: float = 20.0


settings = Settings()
