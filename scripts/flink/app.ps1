# 启动 Kafka/Flink 栈并部署真实业务 Flink SQL 作业。

$ErrorActionPreference = 'Stop'
$root = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$compose = @('compose', '-p', 'sm-flink-demo', '-f', (Join-Path $root 'compose.flink.yml'))

function Invoke-StreamCompose {
    & docker @compose @args
    if ($LASTEXITCODE -ne 0) { throw "Flink Compose command failed: $args" }
}

if (!(Test-Path (Join-Path $root 'target/flink-demo/flink-sql-connector-kafka.jar') -PathType Leaf)) {
    throw 'Run scripts/flink/demo.ps1 to obtain the Kafka connector first.'
}
Invoke-StreamCompose up -d --wait --wait-timeout 120
# 创建业务输入与输出主题，随后提交业务计算作业。
foreach ($topic in @('activity-behavior', 'activity-interest-windows')) {
    Invoke-StreamCompose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --create --if-not-exists --topic $topic --partitions 1 --replication-factor 1
}
$ready = $false
for ($i = 0; $i -lt 30; $i++) {
    try {
        $overview = Invoke-RestMethod http://127.0.0.1:18081/overview -TimeoutSec 2
        $ready = $overview.taskmanagers -gt 0
        if ($ready) { break }
    } catch { }
    Start-Sleep -Seconds 1
}
if (!$ready) { throw 'Flink TaskManager did not register' }
$jobs = (Invoke-RestMethod http://127.0.0.1:18081/jobs/overview).jobs
if (!($jobs | Where-Object { $_.name -match 'app_interest_output' -and $_.state -eq 'RUNNING' })) {
    Invoke-StreamCompose exec -T jobmanager /opt/flink/bin/sql-client.sh -f /demo/activity-interest-app.sql
}
for ($i = 0; $i -lt 20; $i++) {
    $jobs = (Invoke-RestMethod http://127.0.0.1:18081/jobs/overview).jobs
    if ($jobs | Where-Object { $_.name -match 'app_interest_output' -and $_.state -eq 'RUNNING' }) {
        Write-Output 'Application interest job is running.'
        return
    }
    Start-Sleep -Seconds 1
}
throw 'Application interest job did not reach RUNNING. Check the SQL Client output and Flink UI.'
