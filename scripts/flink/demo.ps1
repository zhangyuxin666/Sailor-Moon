# 写入模拟行为并检查 Flink 窗口结果。

$ErrorActionPreference = 'Stop'
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$compose = @('compose', '-p', 'sm-flink-demo', '-f', (Join-Path $root 'compose.flink.yml'))
$topic = 'activity-behavior-demo'

function Invoke-DemoCompose {
    & docker @compose @args
    if ($LASTEXITCODE -ne 0) {
        throw "Docker Compose command failed: $args"
    }
}

$artifact = 'https://repo.maven.apache.org/maven2/org/apache/flink/flink-sql-connector-kafka/3.4.0-1.20/flink-sql-connector-kafka-3.4.0-1.20.jar'
$folder = Join-Path $root 'target/flink-demo'
$connector = Join-Path $folder 'flink-sql-connector-kafka.jar'
if (!(Test-Path -LiteralPath $connector -PathType Leaf)) {
    New-Item -ItemType Directory -Path $folder -Force | Out-Null
    $download = "$connector.download"
    & curl.exe -fsSL --continue-at - --retry 2 --max-time 180 --output $download $artifact
    if ($LASTEXITCODE -ne 0) { throw 'Kafka connector download failed' }
    Move-Item -LiteralPath $download -Destination $connector
}
Invoke-DemoCompose up -d --wait --wait-timeout 120
Invoke-DemoCompose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --create --if-not-exists --topic $topic --partitions 1 --replication-factor 1

$overview = $null
for ($i = 0; $i -lt 30; $i++) {
    try {
        $overview = Invoke-RestMethod http://127.0.0.1:18081/overview -TimeoutSec 2
        if ($overview.taskmanagers -gt 0) { break }
    } catch { }
    Start-Sleep -Seconds 1
}
if (!$overview -or $overview.taskmanagers -lt 1) { throw 'Flink TaskManager did not register' }

$jobs = (Invoke-RestMethod http://127.0.0.1:18081/jobs/overview).jobs
if (!($jobs | Where-Object { $_.name -match 'interest_window_output' -and $_.state -eq 'RUNNING' })) {
    Invoke-DemoCompose exec -T jobmanager /opt/flink/bin/sql-client.sh -f /demo/activity-interest-stream.sql
}

$account = 'demo-' + [Guid]::NewGuid().ToString('N').Substring(0, 10)
$start = [long]([Math]::Floor([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() / 60000) * 60000)
$events = @(
    @{account_id=$account;category='technology';event_type='view';duration_ms=0;event_time_ms=$start+1000}
    @{account_id=$account;category='technology';event_type='dwell';duration_ms=35000;event_time_ms=$start+2000}
    @{account_id=$account;category='technology';event_type='share_clicked';duration_ms=0;event_time_ms=$start+3000}
    @{account_id=$account;category='technology';event_type='favorite';duration_ms=0;event_time_ms=$start+4000}
    @{account_id='window-marker';category='general';event_type='view';duration_ms=0;event_time_ms=$start+66000}
)
$events | ForEach-Object { ConvertTo-Json -InputObject $_ -Compress } |
    & docker @compose exec -T kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 --topic $topic
if ($LASTEXITCODE -ne 0) { throw 'Kafka producer failed' }

for ($i = 0; $i -lt 45; $i++) {
    $result = Invoke-DemoCompose logs --no-color taskmanager |
        Select-String -Pattern "\[${account}, technology, .*, 1, 35000, 1, 11\]" |
        Select-Object -Last 1
    if ($result) {
        Write-Output $result.Line
        Write-Output 'PASS: views=1, dwell_ms=35000, share_clicks=1, score=11'
        return
    }
    Start-Sleep -Seconds 1
}
throw "No matching window output for $account. See Flink UI and TaskManager logs."
