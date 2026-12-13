param(
    [string]$Url = "http://localhost:8080/api/v1/webhooks/github",
    [string]$RepoFullName = "Bharat1002/sample-app",
    [string]$Branch = "main",
    [string]$CommitSha = "",
    [string]$CommitMessage = "feat: simulated local push event",
    [string]$WebhookSecret = "dev-github-webhook-secret",
    [string]$EventType = "push",
    [string]$DeliveryId = ""
)

$ErrorActionPreference = "Stop"

if ([string]::IsNullOrWhiteSpace($CommitSha)) {
    $CommitSha = ([guid]::NewGuid().ToString("N") + "01234567").Substring(0, 40)
}
if ([string]::IsNullOrWhiteSpace($DeliveryId)) {
    $DeliveryId = [guid]::NewGuid().ToString()
}

$payloadObj = @{
    ref = "refs/heads/$Branch"
    after = $CommitSha
    repository = @{
        full_name = $RepoFullName
        name = ($RepoFullName -split "/")[1]
        owner = @{
            name = ($RepoFullName -split "/")[0]
        }
    }
    head_commit = @{
        id = $CommitSha
        message = $CommitMessage
    }
}

$body = $payloadObj | ConvertTo-Json -Depth 5 -Compress
$bodyBytes = [System.Text.Encoding]::UTF8.GetBytes($body)

$hmac = New-Object System.Security.Cryptography.HMACSHA256
$hmac.Key = [System.Text.Encoding]::UTF8.GetBytes($WebhookSecret)
$hashBytes = $hmac.ComputeHash($bodyBytes)
$sigHex = ($hashBytes | ForEach-Object { $_.ToString("x2") }) -join ""
$signature = "sha256=$sigHex"

$headers = @{
    "X-GitHub-Event"      = $EventType
    "X-GitHub-Delivery"   = $DeliveryId
    "X-Hub-Signature-256" = $signature
}

Write-Host "Sending signed GitHub '$EventType' webhook to $Url" -ForegroundColor Cyan
Write-Host "  Repo:     $RepoFullName ($Branch @ $($CommitSha.Substring(0, 8)))"
Write-Host "  Delivery: $DeliveryId"

$response = Invoke-RestMethod -Method Post -Uri $Url -Headers $headers -Body $body -ContentType "application/json"
$response | ConvertTo-Json -Depth 5
