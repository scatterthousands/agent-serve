import os

from app import config


def test_native_startup_reads_project_env_with_process_override(tmp_path, monkeypatch):
    (tmp_path / "docker-compose.yml").touch()
    (tmp_path / ".env").write_text(
        "SMARTSHOP_INTERNAL_SECRET=test-secret\n"
        "AGENT_MODEL_MODE=openai\n"
        "AGENT_MODEL_NAME=deepseek-flash\n"
        "AGENT_MODEL_BASE_URL=https://api.deepseek.com\n"
        "AGENT_MODEL_API_KEY='fixture-key'\n",
        encoding="utf-8-sig",
    )
    monkeypatch.setattr(config, "PROJECT_ROOT", tmp_path)
    for name in (
        "SMARTSHOP_INTERNAL_SECRET",
        "AGENT_MODEL_MODE",
        "AGENT_MODEL_NAME",
        "AGENT_MODEL_BASE_URL",
        "AGENT_MODEL_API_KEY",
    ):
        monkeypatch.delenv(name, raising=False)

    settings = config.Settings.from_env()
    settings.validate()
    assert settings.model_mode == "openai"
    assert settings.model_name == "deepseek-flash"
    assert settings.model_base_url == "https://api.deepseek.com"
    assert settings.model_key == "fixture-key"
    assert "AGENT_MODEL_API_KEY" not in os.environ

    monkeypatch.setenv("AGENT_MODEL_MODE", "fake")
    assert config.Settings.from_env().model_mode == "fake"
