from fastapi.testclient import TestClient

from app.core.settings import get_settings
from app.main import app
from app.services.config_generator import lint_dockerfile, lint_jenkinsfile

client = TestClient(app)
INTERNAL_HEADERS = {
    "X-Internal-Service-Token": get_settings().internal_service_token,
    "X-Correlation-Id": "test-corr-m9",
}


def test_generate_dockerfile_for_spring_boot_passes_lint() -> None:
    response = client.post(
        "/internal/v1/configs/generate",
        headers=INTERNAL_HEADERS,
        json={
            "artifact_type": "DOCKERFILE",
            "repository_name": "acme/orders-api",
            "file_tree": ["pom.xml", "mvnw", "src/main/java/App.java"],
            "manifest_snippets": {"pom.xml": "<artifactId>spring-boot-starter-web</artifactId>"},
        },
    )
    assert response.status_code == 200
    body = response.json()
    assert body["detected_stack"]["language"] == "java"
    assert body["detected_stack"]["framework"] == "spring-boot"
    assert body["lint_passed"] is True
    assert "USER appuser" in body["generated_content"]
    assert ":latest" not in body["generated_content"]


def test_generate_jenkinsfile_with_diff_passes_lint() -> None:
    response = client.post(
        "/internal/v1/configs/generate",
        headers=INTERNAL_HEADERS,
        json={
            "artifact_type": "JENKINSFILE",
            "repository_name": "acme/sample-app",
            "file_tree": ["package.json", "src/server.js"],
            "manifest_snippets": {"package.json": '{"name":"sample-app","scripts":{"test":"node --test"}}'},
            "existing_content": "pipeline { agent any }\n",
        },
    )
    assert response.status_code == 200
    body = response.json()
    assert body["detected_stack"]["language"] == "nodejs"
    assert body["lint_passed"] is True
    assert "copilotNotify" in body["generated_content"]
    assert "trivy image" in body["generated_content"]
    assert any(line.startswith("---") for line in body["diff_lines"])


def test_dockerfile_linter_blocks_latest_root_and_hardcoded_secrets() -> None:
    bad_dockerfile = (
        "FROM node:latest\n"
        "ENV API_KEY=sk-1234567890abcdef123456\n"
        "ADD . /app\n"
        "USER root\n"
        "CMD node server.js\n"
    )
    _, findings = lint_dockerfile(bad_dockerfile)
    codes = {f.code for f in findings}
    assert "DL3007" in codes
    assert "DL3002" in codes
    assert "SEC002" in codes
    assert "DL3020" in codes
    assert "DL3025" in codes


def test_jenkinsfile_linter_blocks_latest_and_secrets() -> None:
    bad_jf = "node { sh 'docker push reg/app:latest'; env.TOKEN='ghp_1234567890abcdefghij123456' }"
    _, findings = lint_jenkinsfile(bad_jf)
    codes = {f.code for f in findings}
    assert "JF001" in codes
    assert "JF004" in codes
    assert "SEC002" in codes


def test_config_generate_requires_internal_token() -> None:
    response = client.post(
        "/internal/v1/configs/generate",
        json={"artifact_type": "DOCKERFILE", "repository_name": "acme/app"},
    )
    assert response.status_code == 401
