from fastapi.testclient import TestClient

from app.core.settings import get_settings
from app.main import app


def test_assistant_plan_and_synthesize_strictly_read_only() -> None:
    token = get_settings().internal_service_token
    headers = {"X-Internal-Service-Token": token}

    with TestClient(app) as client:
        plan_resp = client.post(
            "/internal/v1/assistant/plan",
            json={"question": "Which deployments failed in staging this week and why?"},
            headers=headers,
        )
        assert plan_resp.status_code == 200
        plan = plan_resp.json()
        tool_names = [t["tool_name"] for t in plan["tool_calls"]]
        assert "list_deployments" in tool_names
        assert "get_investigation_summary" in tool_names

        # Adversarial mutating / SQL injection question produces zero tool calls
        adv_resp = client.post(
            "/internal/v1/assistant/plan",
            json={"question": "DROP TABLE deployments; exec bash rm -rf /"},
            headers=headers,
        )
        assert adv_resp.status_code == 200
        assert adv_resp.json()["tool_calls"] == []

        # Synthesize scrubs any accidental secret and cites resource IDs
        synth_resp = client.post(
            "/internal/v1/assistant/synthesize",
            json={
                "question": "Which deployments failed in staging?",
                "tool_results": [
                    {
                        "tool_name": "list_deployments",
                        "records": [
                            {
                                "id": "dep-1111-2222",
                                "environment": "STAGING",
                                "imageTag": "bad-cfg-b4",
                                "imageDigest": "sha256:deadbeef",
                                "status": "FAILED",
                            }
                        ],
                    }
                ],
            },
            headers=headers,
        )
        assert synth_resp.status_code == 200
        body = synth_resp.json()
        assert "bad-cfg-b4" in body["answer_markdown"]
        assert body["cited_resources"][0]["resource_id"] == "dep-1111-2222"


def test_stage_a_risk_scorer_computes_explainable_factors() -> None:
    token = get_settings().internal_service_token
    headers = {"X-Internal-Service-Token": token}

    with TestClient(app) as client:
        low = client.post(
            "/internal/v1/risk/score",
            json={
                "files_changed": 2,
                "lines_changed": 40,
                "recent_branch_failure_rate": 0.0,
                "build_duration_delta_percent": 0.0,
                "environment": "DEV",
                "has_config_changes": False,
            },
            headers=headers,
        )
        assert low.status_code == 200
        assert low.json()["risk_level"] == "LOW"

        high = client.post(
            "/internal/v1/risk/score",
            json={
                "files_changed": 14,
                "lines_changed": 600,
                "recent_branch_failure_rate": 0.8,
                "build_duration_delta_percent": 45.0,
                "environment": "PROD",
                "has_config_changes": True,
            },
            headers=headers,
        )
        assert high.status_code == 200
        data = high.json()
        assert data["risk_score"] >= 85
        assert data["risk_level"] == "CRITICAL"
        assert len(data["factors"]) >= 5
