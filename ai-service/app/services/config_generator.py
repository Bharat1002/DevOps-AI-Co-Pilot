import difflib
import json
import re
import shutil
import subprocess
from typing import Any

from app.schemas.configs import ConfigGenerateRequest, ConfigGenerateResponse, LintFinding
from app.safety.redactor import verify_and_redact

_SECRET_PATTERN = re.compile(
    r"(AKIA[0-9A-Z]{16}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-[A-Za-z0-9]{16,}|AIza[0-9A-Za-z\-_]{20,}|(PASSWORD|SECRET|API_KEY|TOKEN)\s*=\s*['\"]?[A-Za-z0-9_\-./+]{8,})",
    re.IGNORECASE,
)


def detect_stack(file_tree: list[str], manifest_snippets: dict[str, str]) -> dict[str, Any]:
    normalized_files = {f.lower().strip("/") for f in file_tree}
    basenames = {f.split("/")[-1] for f in normalized_files}
    snippet_keys = {k.lower().split("/")[-1]: v for k, v in manifest_snippets.items()}

    if "pom.xml" in basenames or "pom.xml" in snippet_keys:
        pom = snippet_keys.get("pom.xml", "")
        framework = "spring-boot" if "spring-boot" in pom.lower() else "java-maven"
        return {
            "language": "java",
            "runtime": "eclipse-temurin:25",
            "framework": framework,
            "package_manager": "maven",
            "port": 8080,
            "test_command": "./mvnw -B test",
            "build_command": "./mvnw -B clean package -DskipTests",
        }

    if (
        "pyproject.toml" in basenames
        or "requirements.txt" in basenames
        or "pyproject.toml" in snippet_keys
        or "requirements.txt" in snippet_keys
    ):
        py_meta = (
            snippet_keys.get("pyproject.toml", "") + "\n" + snippet_keys.get("requirements.txt", "")
        ).lower()
        framework = "fastapi" if "fastapi" in py_meta else "python"
        return {
            "language": "python",
            "runtime": "python:3.14-slim",
            "framework": framework,
            "package_manager": "uv" if "pyproject.toml" in basenames or "pyproject.toml" in snippet_keys else "pip",
            "port": 8000,
            "test_command": "pytest -v",
            "build_command": "uv pip install --no-cache .",
        }

    if "go.mod" in basenames or "go.mod" in snippet_keys:
        return {
            "language": "go",
            "runtime": "golang:1.24-alpine",
            "framework": "go-http",
            "package_manager": "go-modules",
            "port": 8080,
            "test_command": "go test ./...",
            "build_command": "CGO_ENABLED=0 go build -o /out/app .",
        }

    pkg_raw = snippet_keys.get("package.json", "")
    framework = "node-http"
    port = 3000
    test_cmd = "npm test"
    build_cmd = "npm run build"
    if pkg_raw:
        try:
            pkg = json.loads(pkg_raw)
            deps = {**pkg.get("dependencies", {}), **pkg.get("devDependencies", {})}
            scripts = pkg.get("scripts", {})
            if "next" in deps:
                framework = "nextjs"
            elif "express" in deps:
                framework = "express"
            if "test" in scripts:
                test_cmd = "npm test"
            if "build" not in scripts:
                build_cmd = "npm test"
        except json.JSONDecodeError:
            pass

    return {
        "language": "nodejs",
        "runtime": "node:26-alpine",
        "framework": framework,
        "package_manager": "npm",
        "port": port,
        "test_command": test_cmd,
        "build_command": build_cmd,
    }


def _render_dockerfile(stack: dict[str, Any]) -> str:
    lang = stack["language"]
    port = stack["port"]

    if lang == "java":
        return (
            "# syntax=docker/dockerfile:1.7\n"
            "FROM eclipse-temurin:25-jdk-alpine AS builder\n"
            "WORKDIR /workspace\n"
            "COPY mvnw pom.xml ./\n"
            "COPY .mvn ./.mvn\n"
            "RUN chmod +x mvnw && ./mvnw -B dependency:go-offline\n"
            "COPY src ./src\n"
            "RUN ./mvnw -B clean package -DskipTests\n\n"
            "FROM eclipse-temurin:25-jre-alpine AS runtime\n"
            "WORKDIR /app\n"
            "RUN addgroup -S appgroup && adduser -S appuser -G appgroup\n"
            "COPY --from=builder --chown=appuser:appgroup /workspace/target/*.jar /app/app.jar\n"
            "USER appuser\n"
            f"EXPOSE {port}\n"
            f'HEALTHCHECK --interval=30s --timeout=3s --start-period=20s --retries=3 CMD wget -qO- http://127.0.0.1:{port}/actuator/health || exit 1\n'
            'ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]\n'
        )

    if lang == "python":
        return (
            "# syntax=docker/dockerfile:1.7\n"
            "FROM python:3.14-slim AS builder\n"
            "WORKDIR /workspace\n"
            "COPY --from=ghcr.io/astral-sh/uv:0.6.14 /uv /usr/local/bin/uv\n"
            "ENV UV_COMPILE_BYTECODE=1 UV_LINK_MODE=copy\n"
            "COPY pyproject.toml ./\n"
            "COPY app ./app\n"
            "RUN uv venv /opt/venv && VIRTUAL_ENV=/opt/venv uv pip install --no-cache .\n\n"
            "FROM python:3.14-slim AS runtime\n"
            "WORKDIR /app\n"
            "RUN groupadd --system appgroup && useradd --system --gid appgroup appuser\n"
            "COPY --from=builder --chown=appuser:appgroup /opt/venv /opt/venv\n"
            "COPY --chown=appuser:appgroup app ./app\n"
            'ENV PATH="/opt/venv/bin:$PATH" PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1\n'
            "USER appuser\n"
            f"EXPOSE {port}\n"
            f'HEALTHCHECK --interval=30s --timeout=3s --start-period=15s --retries=3 CMD python -c "import urllib.request; urllib.request.urlopen(\'http://127.0.0.1:{port}/health\')" || exit 1\n'
            'CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]\n'
        )

    if lang == "go":
        return (
            "# syntax=docker/dockerfile:1.7\n"
            "FROM golang:1.24-alpine AS builder\n"
            "WORKDIR /workspace\n"
            "COPY go.mod go.sum* ./\n"
            "RUN go mod download\n"
            "COPY . .\n"
            "RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags='-s -w' -o /out/app .\n\n"
            "FROM alpine:3.21 AS runtime\n"
            "WORKDIR /app\n"
            "RUN addgroup -S appgroup && adduser -S appuser -G appgroup\n"
            "COPY --from=builder --chown=appuser:appgroup /out/app /app/app\n"
            "USER appuser\n"
            f"EXPOSE {port}\n"
            f'HEALTHCHECK --interval=30s --timeout=3s --retries=3 CMD wget -qO- http://127.0.0.1:{port}/health || exit 1\n'
            'ENTRYPOINT ["/app/app"]\n'
        )

    if stack.get("framework") == "nextjs":
        return (
            "# syntax=docker/dockerfile:1.7\n"
            "FROM node:26-alpine AS deps\n"
            "WORKDIR /workspace\n"
            "COPY package.json package-lock.json* ./\n"
            "RUN npm ci --no-audit --no-fund || npm install --no-audit --no-fund\n\n"
            "FROM node:26-alpine AS builder\n"
            "WORKDIR /workspace\n"
            "COPY --from=deps /workspace/node_modules ./node_modules\n"
            "COPY . .\n"
            "ENV NEXT_TELEMETRY_DISABLED=1\n"
            "RUN npm run build\n\n"
            "FROM node:26-alpine AS runtime\n"
            "WORKDIR /app\n"
            f"ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 PORT={port} HOSTNAME=0.0.0.0\n"
            "RUN addgroup -S appgroup && adduser -S appuser -G appgroup\n"
            "COPY --from=builder --chown=appuser:appgroup /workspace/.next/standalone ./\n"
            "COPY --from=builder --chown=appuser:appgroup /workspace/.next/static ./.next/static\n"
            "USER appuser\n"
            f"EXPOSE {port}\n"
            f'HEALTHCHECK --interval=30s --timeout=3s --start-period=15s --retries=3 CMD wget -qO- http://127.0.0.1:{port}/ || exit 1\n'
            'CMD ["node", "server.js"]\n'
        )

    return (
        "# syntax=docker/dockerfile:1.7\n"
        "FROM node:26-alpine AS runtime\n"
        "WORKDIR /app\n"
        f"ENV NODE_ENV=production PORT={port}\n"
        "RUN addgroup -S appgroup && adduser -S appuser -G appgroup\n"
        "COPY --chown=appuser:appgroup package.json package-lock.json* ./\n"
        "RUN npm ci --omit=dev --no-audit --no-fund || npm install --omit=dev --no-audit --no-fund\n"
        "COPY --chown=appuser:appgroup src ./src\n"
        "USER appuser\n"
        f"EXPOSE {port}\n"
        f'HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 CMD wget -qO- http://127.0.0.1:{port}/health || exit 1\n'
        'CMD ["node", "src/server.js"]\n'
    )


def _render_jenkinsfile(repo_name: str, registry_url: str, stack: dict[str, Any]) -> str:
    safe_image = re.sub(r"[^a-z0-9._-]", "-", repo_name.lower().split("/")[-1]).strip("-") or "app"
    test_cmd = stack["test_command"]
    return f"""@Library('copilot-shared-lib') _

pipeline {{
  agent any

  options {{
    timestamps()
    timeout(time: 20, unit: 'MINUTES')
    disableConcurrentBuilds()
  }}

  parameters {{
    string(name: 'EXECUTION_ID', defaultValue: '', description: 'Control plane execution UUID')
    string(name: 'GIT_BRANCH', defaultValue: 'main', description: 'Branch to build')
    string(name: 'COMMIT_SHA', defaultValue: '', description: 'Commit SHA')
  }}

  environment {{
    REGISTRY = '{registry_url}'
    IMAGE_NAME = '{safe_image}'
    IMAGE_TAG = "${{params.COMMIT_SHA ? params.COMMIT_SHA.take(12) : env.BUILD_NUMBER}}"
  }}

  stages {{
    stage('Checkout') {{
      steps {{
        checkout scm
      }}
    }}

    stage('Test') {{
      steps {{
        sh '{test_cmd}'
      }}
    }}

    stage('Build & Push Image') {{
      steps {{
        script {{
          def fullRef = "${{env.REGISTRY}}/${{env.IMAGE_NAME}}:${{env.IMAGE_TAG}}"
          sh "docker build -t ${{fullRef}} ."
          sh "docker push ${{fullRef}}"
          env.IMAGE_DIGEST = sh(
            script: "docker inspect --format='{{{{index .RepoDigests 0}}}}' ${{fullRef}} | awk -F@ '{{print $2}}'",
            returnStdout: true
          ).trim()
        }}
      }}
    }}

    stage('Container Security Scan') {{
      steps {{
        sh "trivy image --exit-code 1 --severity CRITICAL --no-progress ${{env.REGISTRY}}/${{env.IMAGE_NAME}}:${{env.IMAGE_TAG}}"
      }}
    }}
  }}

  post {{
    success {{
      copilotNotify(
        executionId: params.EXECUTION_ID,
        status: 'SUCCEEDED',
        imageDigest: env.IMAGE_DIGEST ?: ''
      )
    }}
    failure {{
      copilotNotify(
        executionId: params.EXECUTION_ID,
        status: 'FAILED',
        imageDigest: ''
      )
    }}
  }}
}}
"""


def lint_dockerfile(content: str) -> tuple[str, list[LintFinding]]:
    findings: list[LintFinding] = []
    engine = "hadolint-compat-static"

    hadolint_bin = shutil.which("hadolint")
    if hadolint_bin:
        try:
            proc = subprocess.run(
                [hadolint_bin, "--format", "json", "-"],
                input=content,
                text=True,
                capture_output=True,
                timeout=10,
                check=False,
            )
            if proc.stdout.strip().startswith("["):
                engine = "hadolint"
                parsed = json.loads(proc.stdout)
                for item in parsed:
                    sev = str(item.get("level", "warning")).lower()
                    if sev not in ("error", "warning", "info"):
                        sev = "warning"
                    findings.append(
                        LintFinding(
                            code=str(item.get("code", "DL0000")),
                            severity=sev,  # type: ignore[arg-type]
                            line=max(1, int(item.get("line", 1))),
                            message=str(item.get("message", "Hadolint finding")),
                        )
                    )
        except Exception:
            engine = "hadolint-compat-static"

    lines = content.splitlines()
    last_user: str | None = None
    has_from = False
    existing_keys = {(f.code, f.line) for f in findings}

    def add_finding(code: str, severity: str, line_no: int, message: str) -> None:
        if (code, line_no) not in existing_keys:
            existing_keys.add((code, line_no))
            findings.append(LintFinding(code=code, severity=severity, line=line_no, message=message))  # type: ignore[arg-type]

    in_continuation = False
    for idx, raw in enumerate(lines, start=1):
        stripped = raw.strip()
        prev_continuation = in_continuation
        in_continuation = stripped.endswith("\\")
        if not stripped or stripped.startswith("#"):
            continue
        upper = stripped.upper()

        if _SECRET_PATTERN.search(stripped):
            add_finding("SEC002", "error", idx, "Potential hardcoded credential or secret detected in Dockerfile.")

        if prev_continuation:
            continue

        if upper.startswith("FROM "):
            has_from = True
            tokens = stripped.split()
            image_ref = next((t for t in tokens[1:] if not t.startswith("--")), "")
            if image_ref and image_ref.lower() != "scratch":
                if ":latest" in image_ref.lower():
                    add_finding("DL3007", "error", idx, "Using `:latest` tag is disallowed; pin an explicit version.")
                elif ":" not in image_ref and "@" not in image_ref:
                    add_finding("DL3006", "error", idx, "Always tag the version of an image explicitly.")

        if upper.startswith("ADD ") and not ("http://" in stripped or "https://" in stripped or ".tar" in stripped):
            add_finding("DL3020", "warning", idx, "Use COPY instead of ADD for local files and folders.")

        if upper.startswith("USER "):
            last_user = stripped.split()[1].strip().lower()

        if (upper.startswith("CMD ") or upper.startswith("ENTRYPOINT ")) and "[" not in stripped:
            add_finding("DL3025", "warning", idx, "Use JSON array notation for CMD and ENTRYPOINT.")

    if not has_from:
        add_finding("DL3000", "error", 1, "Dockerfile must contain at least one FROM instruction.")

    if last_user is None or last_user in ("root", "0", "0:0"):
        add_finding("DL3002", "error", max(1, len(lines)), "Final stage must switch to a non-root USER (e.g., USER appuser).")

    return engine, findings


def lint_jenkinsfile(content: str) -> tuple[str, list[LintFinding]]:
    findings: list[LintFinding] = []
    lines = content.splitlines()

    if "pipeline" not in content:
        findings.append(LintFinding(code="JF001", severity="error", line=1, message="Missing declarative `pipeline { ... }` block."))
    if "post" not in content:
        findings.append(LintFinding(code="JF002", severity="warning", line=max(1, len(lines)), message="Add a `post` section to report build outcomes."))
    if ":latest" in content:
        findings.append(LintFinding(code="JF004", severity="error", line=1, message="Avoid pushing mutable `:latest` tags; tag images with commit SHA or build number."))

    for idx, line in enumerate(lines, start=1):
        if _SECRET_PATTERN.search(line):
            findings.append(LintFinding(code="SEC002", severity="error", line=idx, message="Potential hardcoded secret detected in Jenkinsfile."))

    return "jenkinsfile-static-linter", findings


def generate_config_draft(request: ConfigGenerateRequest) -> ConfigGenerateResponse:
    # Redact any accidental secret in incoming manifest snippets or existing file before processing
    sanitized_snippets = {k: verify_and_redact(v)[0] for k, v in request.manifest_snippets.items()}
    sanitized_existing = verify_and_redact(request.existing_content)[0] if request.existing_content else None

    stack = detect_stack(request.file_tree, sanitized_snippets)
    if request.artifact_type == "DOCKERFILE":
        generated = _render_dockerfile(stack)
        lint_engine, findings = lint_dockerfile(generated)
    else:
        generated = _render_jenkinsfile(request.repository_name, request.registry_url, stack)
        lint_engine, findings = lint_jenkinsfile(generated)

    diff_lines: list[str] = []
    if sanitized_existing is not None:
        diff_lines = list(
            difflib.unified_diff(
                sanitized_existing.splitlines(),
                generated.splitlines(),
                fromfile=f"existing/{request.artifact_type.lower()}",
                tofile=f"draft/{request.artifact_type.lower()}",
                lineterm="",
            )
        )
    else:
        diff_lines = [f"+{line}" for line in generated.splitlines()]

    lint_passed = not any(f.severity == "error" for f in findings)
    estimated_tokens = max(120, (len(generated) // 4) + 80)

    return ConfigGenerateResponse(
        artifact_type=request.artifact_type,
        detected_stack=stack,
        generated_content=generated,
        diff_lines=diff_lines[:200],
        lint_engine=lint_engine,
        lint_passed=lint_passed,
        lint_findings=findings,
        tokens_used=estimated_tokens,
    )
