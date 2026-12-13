param(
    [string]$BackendUrl = "http://localhost:8080",
    [string]$Email = "demo@copilot.dev",
    [string]$Password = "DemoPass123!"
)

$ErrorActionPreference = "Stop"

# Wait for backend & ai-service readiness
for ($i = 0; $i -lt 30; $i++) {
    try {
        $h = Invoke-WebRequest -UseBasicParsing -TimeoutSec 2 -Uri "$BackendUrl/actuator/health"
        if ($h.StatusCode -eq 200) { break }
    } catch {}
    Start-Sleep -Seconds 2
}

$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession

# Register or login demo user
try {
    $regBody = @{ email = $Email; displayName = "Bharat (Demo Admin)"; password = $Password } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/auth/register" -Body $regBody -ContentType "application/json" -WebSession $session | Out-Null
    Write-Host "Registered demo user: $Email" -ForegroundColor Green
} catch {
    $loginBody = @{ email = $Email; password = $Password } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/auth/login" -Body $loginBody -ContentType "application/json" -WebSession $session | Out-Null
    Write-Host "Logged in existing demo user: $Email" -ForegroundColor Cyan
}

function Get-XsrfHeaders($ws) {
    $cookies = $ws.Cookies.GetCookies($BackendUrl)
    $xsrf = ($cookies | Where-Object { $_.Name -eq "XSRF-TOKEN" } | Select-Object -First 1).Value
    return @{ "X-XSRF-TOKEN" = $xsrf }
}

$me = Invoke-RestMethod -Method Get -Uri "$BackendUrl/api/v1/auth/me" -WebSession $session
$headers = Get-XsrfHeaders $session

# Ensure demo workspace exists
$workspace = $me.workspaces | Where-Object { $_.slug -eq "platform-demo" } | Select-Object -First 1
if (-not $workspace) {
    $wsBody = @{ name = "Platform Engineering"; slug = "platform-demo" } | ConvertTo-Json
    $workspace = Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/workspaces" -Headers $headers -Body $wsBody -ContentType "application/json" -WebSession $session
    Write-Host "Created workspace: $($workspace.name) ($($workspace.id))" -ForegroundColor Green
}
$wid = $workspace.id

# Ensure demo project exists
$projects = Invoke-RestMethod -Method Get -Uri "$BackendUrl/api/v1/workspaces/$wid/projects" -WebSession $session
$project = $projects | Where-Object { $_.slug -eq "sample-app" } | Select-Object -First 1
if (-not $project) {
    $pBody = @{ name = "Sample Orders App"; slug = "sample-app"; description = "Target microservice with Prometheus telemetry & controlled failure modes" } | ConvertTo-Json
    $project = Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/workspaces/$wid/projects" -Headers $headers -Body $pBody -ContentType "application/json" -WebSession $session
    Write-Host "Created project: $($project.name) ($($project.id))" -ForegroundColor Green
}
$pidVal = $project.id

# Ensure DEV & STAGING environments exist
$envs = Invoke-RestMethod -Method Get -Uri "$BackendUrl/api/v1/projects/$pidVal/environments" -WebSession $session
$stagingEnv = $envs | Where-Object { $_.name -eq "STAGING" } | Select-Object -First 1
if (-not $stagingEnv) {
    $envBody = @{ name = "STAGING"; targetConfig = @{ hostPort = 3102; containerPort = 3000; healthPath = "/health" }; requiresApproval = $false } | ConvertTo-Json -Depth 4
    $stagingEnv = Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/projects/$pidVal/environments" -Headers $headers -Body $envBody -ContentType "application/json" -WebSession $session
    Write-Host "Created environment: STAGING ($($stagingEnv.id))" -ForegroundColor Green
}
$devEnv = $envs | Where-Object { $_.name -eq "DEV" } | Select-Object -First 1
if (-not $devEnv) {
    $envBody = @{ name = "DEV"; targetConfig = @{ hostPort = 3101; containerPort = 3000; healthPath = "/health" }; requiresApproval = $false } | ConvertTo-Json -Depth 4
    $devEnv = Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/projects/$pidVal/environments" -Headers $headers -Body $envBody -ContentType "application/json" -WebSession $session
}

# Ensure GitHub & Jenkins integrations exist
$integrations = Invoke-RestMethod -Method Get -Uri "$BackendUrl/api/v1/workspaces/$wid/integrations" -WebSession $session
$ghInt = $integrations | Where-Object { $_.provider -eq "GITHUB" } | Select-Object -First 1
if (-not $ghInt) {
    $ghBody = @{ provider = "GITHUB"; name = "GitHub Demo"; baseUrl = "https://api.github.com"; secret = "ghp_demo_local_placeholder_token_1234"; webhookSecret = "dev-github-webhook-secret" } | ConvertTo-Json
    $ghInt = Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/workspaces/$wid/integrations" -Headers $headers -Body $ghBody -ContentType "application/json" -WebSession $session
}
$jkInt = $integrations | Where-Object { $_.provider -eq "JENKINS" } | Select-Object -First 1
if (-not $jkInt) {
    $jkToken = (docker exec devops-ai-copilot-jenkins-1 cat /var/jenkins_home/copilot-service-token 2>$null)
    if ($jkToken) { $jkSecret = "admin:" + $jkToken.Trim() } else { $jkSecret = "admin:admin_dev_password_change_me" }
    $jkBody = @{ provider = "JENKINS"; name = "Local Jenkins JCasC"; baseUrl = "http://jenkins:8080"; secret = $jkSecret; webhookSecret = "dev-jenkins-webhook-secret-change-me" } | ConvertTo-Json
    $jkInt = Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/workspaces/$wid/integrations" -Headers $headers -Body $jkBody -ContentType "application/json" -WebSession $session
}

# Ensure repository & mapping exist
$repos = Invoke-RestMethod -Method Get -Uri "$BackendUrl/api/v1/projects/$pidVal/repositories" -WebSession $session
$repo = $repos | Where-Object { $_.name -eq "sample-app" } | Select-Object -First 1
if (-not $repo) {
    $rBody = @{ integrationId = $ghInt.id; owner = "Bharat1002"; name = "sample-app"; defaultBranch = "main" } | ConvertTo-Json
    $repo = Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/projects/$pidVal/repositories/import" -Headers $headers -Body $rBody -ContentType "application/json" -WebSession $session
    $mBody = @{ branchPattern = "main"; jenkinsJobName = "sample-app-pipeline"; autoDeployEnvId = $stagingEnv.id; enabled = $true } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/repositories/$($repo.id)/mappings" -Headers $headers -Body $mBody -ContentType "application/json" -WebSession $session | Out-Null
    $mBody2 = @{ branchPattern = "demo/*"; jenkinsJobName = "sample-app-pipeline"; enabled = $true } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/repositories/$($repo.id)/mappings" -Headers $headers -Body $mBody2 -ContentType "application/json" -WebSession $session | Out-Null
    Write-Host "Imported repository Bharat1002/sample-app with main & demo/* mappings" -ForegroundColor Green
}

# Seed sample pipeline executions + healthy & failed deployments + live AI RCA if empty
$existingDeploys = Invoke-RestMethod -Method Get -Uri "$BackendUrl/api/v1/projects/$pidVal/deployments" -WebSession $session
if ($existingDeploys.totalElements -eq 0) {
    $sql = @"
WITH exec_ok AS (
  INSERT INTO pipeline_executions (workspace_id, repository_id, trigger_source, commit_sha, commit_message, branch, jenkins_build_number, jenkins_build_url, status, started_at, finished_at, created_at)
  VALUES ('$wid', '$($repo.id)', 'WEBHOOK', 'e2e123456789abcdef0123456789abcdef012345', 'feat: release orders v1.0.0', 'main', 3, 'http://localhost:8081/job/sample-app-pipeline/3/', 'SUCCEEDED', now() - interval '2 hours', now() - interval '118 minutes', now() - interval '2 hours')
  RETURNING id
),
st1 AS (
  INSERT INTO pipeline_stage_executions (execution_id, stage_name, stage_order, status, duration_ms, started_at, finished_at)
  SELECT id, 'Checkout', 1, 'SUCCEEDED', 650, now() - interval '2 hours', now() - interval '119 minutes' FROM exec_ok
  UNION ALL
  SELECT id, 'Test', 2, 'SUCCEEDED', 1240, now() - interval '119 minutes', now() - interval '119 minutes' FROM exec_ok
  UNION ALL
  SELECT id, 'Docker Build & Push', 3, 'SUCCEEDED', 4850, now() - interval '119 minutes', now() - interval '118 minutes' FROM exec_ok
),
dep_good AS (
  INSERT INTO deployments (workspace_id, project_id, environment_id, execution_id, image_repository, image_tag, image_digest, container_id, status, deployed_at, verified_at, created_at)
  SELECT '$wid', '$pidVal', '$($stagingEnv.id)', id, 'localhost:5000/sample-app', 'e2e123456789-b3', 'sha256:ed7506930c6ce26cb9a9478ef0d4c90de41862f16009cc4ed65c561ad1d010ff', 'cid-healthy-v100', 'HEALTHY', now() - interval '118 minutes', now() - interval '117 minutes', now() - interval '118 minutes'
  FROM exec_ok
  RETURNING id
),
dep_bad AS (
  INSERT INTO deployments (workspace_id, project_id, environment_id, image_repository, image_tag, image_digest, container_id, status, deployed_at, created_at)
  VALUES ('$wid', '$pidVal', '$($stagingEnv.id)', 'localhost:5000/sample-app', 'demo-bad-config-b4', 'sha256:deadbeef0000111122223333444455556666777788889999aaaabbbbccccdddd', 'cid-badcfg-v101', 'FAILED', now() - interval '15 minutes', now() - interval '15 minutes')
  RETURNING id
)
INSERT INTO deployment_health_checks (deployment_id, probe_url, http_status, latency_ms, container_status, restart_count, healthy, error_excerpt)
SELECT id, 'http://127.0.0.1:3102/health', 503, 18, 'running', 0, false, 'HTTP 503 body={"status":"DOWN","reason":"Invalid APP_DB_URL configuration: invalid://broken"}' FROM dep_bad;
"@
    $sql | docker exec -i devops-ai-copilot-postgres-1 psql -U copilot -d copilot | Out-Null

    # Trigger live AI investigation on the failed deployment so FastAPI analyzes it through the outbox!
    $deploysAfter = Invoke-RestMethod -Method Get -Uri "$BackendUrl/api/v1/projects/$pidVal/deployments" -WebSession $session
    $badDep = $deploysAfter.items | Where-Object { $_.status -eq "FAILED" } | Select-Object -First 1
    if ($badDep) {
        $inv = Invoke-RestMethod -Method Post -Uri "$BackendUrl/api/v1/deployments/$($badDep.id)/investigations" -Headers $headers -WebSession $session
        Write-Host "Queued live AI investigation: $($inv.id) — waiting for outbox -> FastAPI..." -ForegroundColor Yellow
        Start-Sleep -Seconds 4
        $invDone = Invoke-RestMethod -Method Get -Uri "$BackendUrl/api/v1/investigations/$($inv.id)" -WebSession $session
        Write-Host "Investigation complete: status=$($invDone.status) category=$($invDone.failureCategory) rollback=$($invDone.rollbackRecommended)" -ForegroundColor Green
    }
}

Write-Host "`nDemo workspace ready! Login at http://localhost:3000/login with:" -ForegroundColor Cyan
Write-Host "  Email:    $Email"
Write-Host "  Password: $Password"
