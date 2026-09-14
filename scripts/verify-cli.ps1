$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$values = @{}
foreach ($line in [System.IO.File]::ReadAllLines((Join-Path $projectRoot '.local/verify.env'))) {
    $separator = $line.IndexOf('=')
    if ($separator -gt 0) { $values[$line.Substring(0,$separator)] = $line.Substring($separator+1) }
}
$env:DB_URL = 'jdbc:postgresql://localhost:15432/commerceflow'
$env:DB_USER = 'commerceflow'
$env:DB_PASSWORD = $values['DB_PASSWORD']
$env:JWT_SECRET = $values['JWT_SECRET']
$env:SPRING_CONFIG_IMPORT = 'optional:classpath:verification-no-env.properties'
$env:SPRING_PROFILES_ACTIVE = ''
$env:DEMO_ADMIN_ENABLED = 'false'
$env:SERVER_PORT = '18082'
$env:REDIS_HOST = 'localhost'
$env:REDIS_PORT = '16379'
$env:KAFKA_BOOTSTRAP_SERVERS = 'localhost:19092'
Write-Output 'Starting Java via Maven on port 18082 against isolated verification infrastructure. Ctrl+C stops this process.'
& (Join-Path $projectRoot 'mvnw.cmd') -B -ntp spring-boot:run
exit $LASTEXITCODE
