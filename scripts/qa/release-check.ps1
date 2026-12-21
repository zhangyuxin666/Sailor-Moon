# 在独立项目和临时账号上重复测试。请勿指向工作环境。
param([Parameter(Mandatory)][string]$Bundle,
 [ValidatePattern('^ariareleaseqa[0-9]*$')][string]$Project='ariareleaseqa',
 [ValidateRange(1024,65533)][int]$Port=39380)
$ErrorActionPreference='Stop'
if(!$env:QA_PASS){throw 'Set QA_PASS to a temporary administrator password'}
$bundlePath=(Resolve-Path $Bundle).Path
$env:QA_PROJECT=$Project
$env:QA_PORT=$env:APP_PORT="$Port"
$env:APP1_PORT="$($Port+1)"
$env:APP2_PORT="$($Port+2)"
function Invoke-QACommand {
    $bin=$args[0]
    $params=$args[1..($args.Count-1)]
    & $bin @params
    if($LASTEXITCODE){throw "QA failed: $bin $LASTEXITCODE"}
}
Push-Location "$PSScriptRoot/../.."
try {
    Invoke-QACommand pwsh -NoProfile -File "$bundlePath/deploy.ps1" Start -Project $Project
    Invoke-QACommand node scripts/qa/cluster-chat.cjs --fault
    # 等待故障节点完全重新加入，并使代理重新解析上游。
    Push-Location $bundlePath
    try {
        Invoke-QACommand docker compose -p $Project -f compose.yml up -d --no-build --pull never --wait --wait-timeout 420
        Invoke-QACommand docker compose -p $Project -f compose.yml restart nginx
    } finally {Pop-Location}
    Invoke-QACommand node scripts/qa/cluster-http.cjs
    Invoke-QACommand node scripts/qa/security-check.mjs
    $env:QA_MARK=[guid]::NewGuid().ToString('N')
    Invoke-QACommand node scripts/qa/persist.mjs write
    Invoke-QACommand pwsh -NoProfile -File "$bundlePath/deploy.ps1" Stop -Project $Project
    Push-Location $bundlePath
    try {
        Invoke-QACommand docker compose -p $Project -f compose.yml up -d --no-build --pull never --wait --wait-timeout 420
    } finally {Pop-Location}
    Invoke-QACommand node scripts/qa/persist.mjs read
} finally {Pop-Location}
