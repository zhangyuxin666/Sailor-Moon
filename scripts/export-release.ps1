# 在构建机运行。只从指定 Git 提交提取构建输入，避免复制本地密钥、上传目录及旧 target。
param([Parameter(Mandatory)][string]$Destination,[string]$Revision='HEAD')
$ErrorActionPreference='Stop'
function Invoke-BuildTool([string]$Executable) {
    & $Executable @args
    if($LASTEXITCODE){throw "$Executable failed: $LASTEXITCODE"}
}
$dest=(New-Item -ItemType Directory -Path $Destination -Force).FullName
if(Get-ChildItem -LiteralPath $dest -Force){throw 'Use an empty destination directory'}
$work=(New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) ('aria-'+[guid]::NewGuid().ToString('N')))).FullName
Push-Location "$PSScriptRoot/.."
try {
    $commit=Invoke-BuildTool git rev-parse --verify "$Revision^{commit}"
    $tag='v'+$commit.Substring(0,12)+'-'+[guid]::NewGuid().ToString('N').Substring(0,6)
    Invoke-BuildTool git archive --format=zip -o "$work/code.zip" $commit -- src pom.xml .mvn web deploy/docker deploy/proxy ai_service .dockerignore
    Expand-Archive "$work/code.zip" "$work/context"
    $context="$work/context"
    # 主机 Maven 复用本地缓存，Tomcat 运行阶段从原 Dockerfile 提取，WAR 单独作为构建上下文。
    Push-Location "$context/web"
    try {
        Invoke-BuildTool npm.cmd ci --no-audit --no-fund
        Invoke-BuildTool npm.cmd run build
        Set-Location ..
        Invoke-BuildTool mvn.cmd -B -DskipTests package
    } finally {Pop-Location}
    New-Item -ItemType Directory "$work/runtime" | Out-Null
    Copy-Item "$context/target/activity-assistant-*.war" "$work/runtime/ROOT.war"
    $api=Get-Content "$context/deploy/docker/Dockerfile.api" -Raw
    $runtime=$api.Substring($api.IndexOf('FROM tomcat:')).Replace('COPY --from=build /workspace/target/activity-assistant-*.war','COPY ROOT.war')
    $runtime | Set-Content "$work/runtime/Dockerfile" -Encoding ascii
    Invoke-BuildTool docker build --tag "aria-moon/api:$tag" "$work/runtime"
    foreach($service in 'ai','nginx'){
        Invoke-BuildTool docker build -f "$context/deploy/docker/Dockerfile.$service" --tag "aria-moon/${service}:$tag" $context
    }
    $config=(Get-Content "$PSScriptRoot/../deploy/release/compose.template.yml" -Raw).Replace('__VERSION__',$tag)
    $images=foreach($line in ([regex]::Matches($config,'(?m)^    image: (\S+)') | ForEach-Object {$_.Groups[1].Value} | Sort-Object -Unique)){
        $name=$line
        if(!$line.StartsWith('aria-moon/')){
            docker image inspect $line *> $null
            if($LASTEXITCODE){Invoke-BuildTool docker pull $line}
            $name='aria-moon/'+($line.Split('/')[-1].Split(':')[0])+':'+$tag
            Invoke-BuildTool docker tag $line $name | Out-Null
            $config=$config.Replace("image: $line","image: $name")
        }
        $info=(Invoke-BuildTool docker image inspect $name | ConvertFrom-Json)[0]
        if($info.Architecture -ne 'amd64' -or $info.Os -ne 'linux'){throw "Unsupported $name"}
        [pscustomobject]@{image=$name;source=$line;id=$info.Id;platform='linux/amd64'}
    }
    $config | Set-Content "$dest/compose.yml" -Encoding ascii
    @{commit=$commit;images=$images} | ConvertTo-Json -Depth 4 | Set-Content "$dest/manifest.json" -Encoding ascii
    Copy-Item "$PSScriptRoot/../deploy/release/*" $dest -Exclude 'compose.template.yml'
    $names=@($images.image)
    Invoke-BuildTool docker save -o "$dest/images.tar" @names  # 【镜像导出】将发布清单中的镜像打成离线包。（下一步：镜像导入）
    Get-ChildItem $dest -File | Sort-Object Name | ForEach-Object {
        (Get-FileHash $_.FullName -Algorithm SHA256).Hash+'  '+$_.Name
    } | Set-Content "$dest/SHA256SUMS" -Encoding ascii
    Get-Item "$dest/images.tar" | Select-Object Name,Length
} finally {
    Pop-Location
    if((Split-Path $work -Parent) -eq [IO.Path]::GetTempPath().TrimEnd('\','/') -and (Split-Path $work -Leaf) -match '^aria-[a-f0-9]{32}$'){
        Remove-Item -LiteralPath $work -Recurse -Force
    }
}
