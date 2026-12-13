param(
    [ValidateSet("infra", "ci", "monitoring", "app", "tunnel")]
    [string[]]$Profiles = @("infra")
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path ".env")) {
    Write-Host "Creating .env from .env.example..." -ForegroundColor Yellow
    Copy-Item ".env.example" ".env"
}

$profileArgs = @()
foreach ($p in $Profiles) {
    $profileArgs += @("--profile", $p)
}

Write-Host "Starting Docker Compose profiles: $($Profiles -join ', ')" -ForegroundColor Cyan
docker compose @profileArgs up -d
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

docker compose @profileArgs ps
