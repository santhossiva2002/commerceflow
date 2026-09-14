param([switch]$DemoAdmin)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$envPath = Join-Path $projectRoot '.env'
# Consume only this project's environment file; never emit its contents.
$existing = if (Test-Path -LiteralPath $envPath) { [System.IO.File]::ReadAllText($envPath) } else { '' }
function New-LocalSecret {
    $bytes = New-Object byte[] 48
    $random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($bytes) } finally { $random.Dispose() }
    [Convert]::ToBase64String($bytes)
}
$required = @{ DB_PASSWORD = (New-LocalSecret); JWT_SECRET = (New-LocalSecret) }
if ($DemoAdmin) {
    $required['SPRING_PROFILES_ACTIVE'] = 'dev'
    $required['DEMO_ADMIN_ENABLED'] = 'true'
    $required['DEMO_ADMIN_EMAIL'] = 'admin@example.test'
    $required['DEMO_ADMIN_PASSWORD'] = (New-LocalSecret)
}
$additions = @()
foreach ($name in ($required.Keys | Sort-Object)) {
    if ($existing -notmatch "(?m)^$name=") { $additions += "$name=$($required[$name])" }
}
if ($additions.Count -gt 0) {
    [System.IO.File]::AppendAllText($envPath, "`n" + ($additions -join "`n") + "`n", (New-Object System.Text.UTF8Encoding $false))
}
Write-Output "Local environment prepared; existing keys were preserved. No secret values were printed."
if ($DemoAdmin) { Write-Output "Demo admin configuration is local to .env; existing explicit settings take precedence. Read the password privately in your editor." }
