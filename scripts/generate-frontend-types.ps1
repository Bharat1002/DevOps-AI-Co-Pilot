param(
    [string]$OpenApiUrl = "http://localhost:8080/v3/api-docs",
    [string]$OutputPath = "frontend/src/lib/api/schema.d.ts"
)

$ErrorActionPreference = "Stop"

$outputDir = Split-Path -Parent $OutputPath
if (-not (Test-Path $outputDir)) {
    New-Item -ItemType Directory -Path $outputDir -Force | Out-Null
}

Write-Host "Fetching OpenAPI 3.1 spec from $OpenApiUrl..." -ForegroundColor Cyan
$specPath = Join-Path $env:TEMP "copilot-openapi.json"
Invoke-WebRequest -Uri $OpenApiUrl -OutFile $specPath -UseBasicParsing

Write-Host "Generating TypeScript API types -> $OutputPath" -ForegroundColor Cyan
npx --yes openapi-typescript@7.10.1 $specPath -o $OutputPath
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

Remove-Item -Force -ErrorAction SilentlyContinue $specPath
Write-Host "Generated $OutputPath successfully." -ForegroundColor Green
