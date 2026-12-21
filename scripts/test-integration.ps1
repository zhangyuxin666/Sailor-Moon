#Requires -Version 7.2
param([string]$Maven = "mvn")

$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $false
$project = "sm-integration-" + [guid]::NewGuid().ToString("N")
$compose = @("compose", "--project-name", $project, "--file", "$PSScriptRoot/qa/compose.integration.yml")

function Get-TestPort([string]$Service, [int]$Port) {
    $endpoint = & docker @compose port $Service $Port
    if ($LASTEXITCODE -ne 0 -or "$endpoint" -notmatch '^127\.0\.0\.1:(\d+)$') {
        throw "Cannot resolve isolated port for $Service"
    }
    return $Matches[1]
}

Push-Location (Join-Path $PSScriptRoot "..")
$previous = $env:COMPOSE_DISABLE_ENV_FILE
try {
    $env:COMPOSE_DISABLE_ENV_FILE = "true"
    & docker @compose up -d --wait --wait-timeout 120
    if ($LASTEXITCODE -ne 0) { throw "Failed to start $project" }
    $postgres = Get-TestPort postgres 5432
    $redis = Get-TestPort redis 6379
    $jdbc = "jdbc:postgresql://127.0.0.1:$postgres/activity"
    & $Maven -B -ntp verify "-Dmigration.test.jdbc=$jdbc" "-Dregistration.test.jdbc=$jdbc" `
        "-Dlogin.test.jdbc=$jdbc" "-Dworkspace.test.jdbc=$jdbc" "-Dworkspace.redis.port=$redis"
    if ($LASTEXITCODE -ne 0) { throw "Maven integration checks failed" }
}
finally {
    & docker @compose down --volumes
    $cleanupFailed = $LASTEXITCODE -ne 0
    $env:COMPOSE_DISABLE_ENV_FILE = $previous
    Pop-Location
    if ($cleanupFailed) { Write-Warning "Cleanup failed for $project" }
}
