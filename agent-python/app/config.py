import os
from dataclasses import dataclass
from pathlib import Path

from dotenv import dotenv_values

PROJECT_ROOT = Path(__file__).resolve().parents[2]


@dataclass(frozen=True, slots=True)
class Settings:
    java_url: str
    internal_secret: str
    database_url: str = ""
    sqlite_path: str = ".agent-data/checkpoints.sqlite3"
    model_mode: str = "fake"
    model_base_url: str = "https://api.openai.com/v1"
    model_name: str = "gpt-4o-mini"
    model_key: str = ""
    approval_ttl: int = 600
    run_timeout: int = 35

    @classmethod
    def from_env(cls) -> "Settings":
        local = (
            dotenv_values(PROJECT_ROOT / ".env", encoding="utf-8-sig", interpolate=False)
            if (PROJECT_ROOT / "docker-compose.yml").is_file()
            else {}
        )

        def value(name: str, default: str = "") -> str:
            return os.getenv(name, local.get(name) or default)

        return cls(
            java_url=value("JAVA_BASE_URL", "http://localhost:8080"),
            internal_secret=value("SMARTSHOP_INTERNAL_SECRET"),
            database_url=value("AGENT_DATABASE_URL"),
            sqlite_path=value("AGENT_SQLITE_PATH", ".agent-data/checkpoints.sqlite3"),
            model_mode=value("AGENT_MODEL_MODE", "fake"),
            model_base_url=value("AGENT_MODEL_BASE_URL", "https://api.openai.com/v1"),
            model_name=value("AGENT_MODEL_NAME", "gpt-4o-mini"),
            model_key=value("AGENT_MODEL_API_KEY"),
            approval_ttl=int(value("AGENT_APPROVAL_TTL_SECONDS", "600")),
            run_timeout=int(value("AGENT_RUN_TIMEOUT_SECONDS", "35")),
        )

    def validate(self) -> None:
        if not self.internal_secret:
            raise ValueError("SMARTSHOP_INTERNAL_SECRET is required")
        if self.model_mode not in {"fake", "openai"}:
            raise ValueError("AGENT_MODEL_MODE must be fake or openai")
        if self.model_mode == "openai" and not self.model_key:
            raise ValueError("AGENT_MODEL_API_KEY is required for openai mode")
        if not 1 <= self.approval_ttl <= 600 or not 5 <= self.run_timeout <= 120:
            raise ValueError("Invalid approval TTL or run timeout")
