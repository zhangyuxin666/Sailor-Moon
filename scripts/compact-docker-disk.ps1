$ErrorActionPreference = 'Stop'
$diskPath = 'D:\DockerData\disk\docker_data.vhdx'
$logPath = Join-Path $env:TEMP 'sailor-docker-compact.log'
$commandsPath = Join-Path $env:TEMP 'sailor-docker-compact.txt'
$resultPath = Join-Path $env:TEMP 'sailor-docker-compact-result.txt'
try {
    $principal = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
    if (!$principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Administrator privileges are required.'
    }
    if (!(Test-Path -LiteralPath $diskPath)) { throw 'Docker data disk was not found.' }
    # Compact only the existing, detached disk. Never format, reset, or delete it.
    Get-Process -Name 'Docker Desktop','com.docker.backend','com.docker.build' -ErrorAction SilentlyContinue | Stop-Process -Force
    & wsl.exe --shutdown
    if ($LASTEXITCODE -ne 0) { throw 'WSL shutdown failed.' }
    @("select vdisk file=`"$diskPath`"", 'compact vdisk', 'exit') | Set-Content -LiteralPath $commandsPath -Encoding ASCII
    & diskpart.exe /s $commandsPath 2>&1 | Out-File -LiteralPath $logPath -Encoding utf8
    $diskpartResult = $LASTEXITCODE
    "DiskpartExitCode=$diskpartResult" | Set-Content -LiteralPath $resultPath
} catch {
    $_ | Out-File -LiteralPath $logPath -Encoding utf8 -Append
    'Failed' | Set-Content -LiteralPath $resultPath
    exit 1
}
