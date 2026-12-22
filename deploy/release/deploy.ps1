#Requires -Version 5.1
param([ValidateSet('Start','Import','Check','Stop','Status')][string]$Action='Start',
      [ValidatePattern('^[a-z][a-z0-9-]{2,45}$')][string]$Project='aria-delivery')
$ErrorActionPreference='Stop'
function Invoke-Engine {
    docker @args
    if($LASTEXITCODE){throw "Docker failed: $LASTEXITCODE"}
}
function Invoke-Stack {
    Invoke-Engine compose --env-file .env -p $Project -f compose.yml @args
}
Push-Location $PSScriptRoot
try {
    if($Action -in 'Start','Import','Check'){
        $verified=@()
        foreach($line in Get-Content SHA256SUMS){
            if($line -notmatch '^([A-F0-9]{64})  ([a-z0-9_.-]+)$'){throw 'Invalid checksum entry'}
            $file=$Matches[2]
            if((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $Matches[1]){throw "Checksum mismatch: $file"}
            $verified+=$file
        }
        foreach($required in 'images.tar','compose.yml','manifest.json','deploy.ps1','.env.example'){
            if($required -notin $verified){throw "Missing checksum: $required"}
        }
        'SHA256 OK'
        if($Action -eq 'Check'){return}
        $manifest=Get-Content manifest.json -Raw | ConvertFrom-Json
        foreach($entry in $manifest.images){
            $prior=Invoke-Engine image ls --no-trunc --format '{{.ID}}' $entry.image
            if($prior -and $prior -ne $entry.id){throw "Conflicting tag: $($entry.image)"}
        }
        Invoke-Engine load -i images.tar  # 【镜像导入】将离线包中的镜像加载到本机。（下一步：一键部署）
        foreach($entry in $manifest.images){
            if((Invoke-Engine image inspect --format '{{.Id}}' $entry.image) -ne $entry.id){throw "Image mismatch: $($entry.image)"}
        }
        if($Action -eq 'Import'){return}
    }
    if(!(Test-Path .env)){
        if($Action -ne 'Start'){throw 'No runtime .env'}
        $settings=Get-Content .env.example -Raw
        foreach($key in 'DB_PASS','MQ_PASS','AI_TOKEN'){
            $settings=$settings.Replace("GENERATE_$key",[guid]::NewGuid().ToString('N'))
        }
        $settings | Set-Content .env -Encoding ascii
    }
    switch($Action){
        'Start' {
            $refs=Invoke-Stack config --images | Sort-Object -Unique
            if(Compare-Object @($manifest.images.image) @($refs)){throw 'Compose image list mismatch'}
            Invoke-Stack up -d --no-build --pull never --wait --wait-timeout 420  # 【一键部署】使用本地镜像启动服务并等待就绪。（查看运行节点：双实例与端口）
            Invoke-Stack ps
        }
        'Status' {Invoke-Stack ps}
        'Stop' {Invoke-Stack stop}
    }
} finally {Pop-Location}
