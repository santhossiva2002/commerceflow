$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$localDirectory = Join-Path $projectRoot '.local'
[System.IO.Directory]::CreateDirectory($localDirectory) | Out-Null
$envPath = Join-Path $localDirectory 'verify.env'
if (Test-Path -LiteralPath $envPath) {
    Write-Output 'Verification environment already exists; preserving it.'
    exit 0
}
function New-TestSecret {
    $bytes = New-Object byte[] 48
    $random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($bytes) } finally { $random.Dispose() }
    [Convert]::ToBase64String($bytes)
}
$lines = @(
    'DB_PASSWORD=' + (New-TestSecret)
    'JWT_SECRET=' + (New-TestSecret)
    'SPRING_PROFILES_ACTIVE=dev'
    'DEMO_ADMIN_ENABLED=true'
    'DEMO_ADMIN_EMAIL=admin@example.test'
    'DEMO_ADMIN_PASSWORD=' + (New-TestSecret)
)
[System.IO.File]::WriteAllText($envPath, ($lines -join "`n") + "`n", (New-Object System.Text.UTF8Encoding $false))
Write-Output 'Created isolated verification configuration; no secrets printed.'
