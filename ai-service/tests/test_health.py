from fastapi.testclient import TestClient

from app.main import app


def test_health_returns_200_and_echoes_correlation_id() -> None:
    with TestClient(app) as client:
        response = client.get("/health", headers={"X-Correlation-Id": "m1-ai-health-check"})

    assert response.status_code == 200
    assert response.headers["X-Correlation-Id"] == "m1-ai-health-check"
    body = response.json()
    assert body["status"] == "ok"
    assert body["service"] == "devops-ai-copilot-ai-service"
    assert body["provider"] in {"mock", "openai", "gemini"}


def test_health_generates_correlation_id_when_missing() -> None:
    with TestClient(app) as client:
        response = client.get("/health")

    assert response.status_code == 200
    assert response.headers.get("X-Correlation-Id")


def test_prometheus_metrics_endpoint_returns_200() -> None:
    with TestClient(app) as client:
        client.get("/health")
        response = client.get("/metrics")

    assert response.status_code == 200
    assert "http_request" in response.text or "process_" in response.text
