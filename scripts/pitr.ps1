# 【误删演练】每轮使用独立项目，先备份 A，再插入 B，记录目标时间后删除两条记录。（下一步：隔离演练）
[CmdletBinding()]
param([ValidateRange(1,5)][int]$Rounds=1)
$ErrorActionPreference='Stop'
function Invoke-LabCompose {
    docker compose --env-file $blank -f "$PSScriptRoot/../compose.pitr.yml" -p $project --profile restore @args
    if($LASTEXITCODE){throw "PITR compose failed ($LASTEXITCODE)"}
}
function Read-LabSql([string]$Query,[string]$Node='source'){
    Invoke-LabCompose exec -T -u postgres $Node psql -X -qAt -v ON_ERROR_STOP=1 -c $Query
}
function Remove-Lab {
    if($project -notmatch '^pitr[0-9a-f]{12}$'){throw 'Invalid lab name'}
    Invoke-LabCompose down -v
}
function Save-LabBase {
    $clock=[Diagnostics.Stopwatch]::StartNew()
    Invoke-LabCompose exec -T -u postgres source pg_basebackup -D /base/snapshot -X stream -c fast -l $project  # 【物理基础备份】复制数据库文件并流式接收备份期间的 WAL。（下一步：完整性验证）
    Invoke-LabCompose exec -T -u postgres source pg_verifybackup /base/snapshot  # 【完整性验证】根据备份清单检查文件是否完整。（插入 B 后：恢复目标）
    Invoke-LabCompose exec -T source du -sh /base/snapshot
    "backup+verify seconds $($clock.Elapsed.TotalSeconds)"
}
function Test-LabRestore {
    $clock=[Diagnostics.Stopwatch]::StartNew()
    Invoke-LabCompose up -d --pull never restored
    # 【恢复验证】等恢复库退出回放，再核对恢复库有 A、B 且源库仍为空。（演练结束，清理临时环境）
    Invoke-LabCompose exec -T -u postgres restored sh -ec 'for i in $(seq 1 90); do if [ "$(psql -XAtqc "select pg_is_in_recovery()" 2>/dev/null)" = f ]; then exit 0; fi; sleep 1; done; exit 1'
    $result=Read-LabSql "select string_agg(id,',' order by id) from proof" restored
    "restored=$result seconds=$($clock.Elapsed.TotalSeconds)"
    if($result -ne 'A,B' -or (Read-LabSql 'select count(*) from proof') -ne '0'){throw 'Recovery mismatch'}
}
$blank=New-TemporaryFile
$oldPass=$env:PITR_PASS
$oldTime=$env:TARGET_UTC
try {
    for($round=1;$round -le $Rounds;$round++){
        $project='pitr'+[guid]::NewGuid().ToString('N').Substring(0,12)
        $env:PITR_PASS=[guid]::NewGuid().ToString('N')
        "run=$project"
        try {
            Invoke-LabCompose up -d --pull never --wait source
            Read-LabSql "select version(); create table proof(id text primary key); insert into proof values ('A'); select id from proof"
            Read-LabSql 'select clock_timestamp() as backup_start'
            Save-LabBase
            Read-LabSql "insert into proof values ('B')"
            $env:TARGET_UTC=Read-LabSql "select to_char(clock_timestamp() at time zone 'UTC','YYYY-MM-DD HH24:MI:SS.US')||'+00'"  # 【恢复目标】取数据库时钟，时间点在 B 提交后、误删前。（误删后：日志切换）
            "target=$env:TARGET_UTC"
            Read-LabSql 'delete from proof'
            $count=Read-LabSql 'select count(*) from proof'
            "after delete=$count"
            if($count -ne '0'){throw 'Expected empty source'}
            $wal=Read-LabSql 'select pg_walfile_name(pg_current_wal_insert_lsn())'
            Read-LabSql 'select pg_switch_wal()'  # 【日志切换】结束当前 WAL 段，再等待归档成功。（归档脚本：归档防覆盖）
            for($i=0;$i -lt 60;$i++){
                $state=Read-LabSql "select archived_count,last_archived_wal,failed_count from pg_stat_archiver"
                if($state -match "\|$wal\|0$"){break}
                Start-Sleep 1
            }
            "pg_stat_archiver=$state"
            if($i -eq 60){throw 'Archive incomplete'}
            Invoke-LabCompose restart source
            Invoke-LabCompose up -d --wait --pull never source
            Invoke-LabCompose exec -T source ls -l "/archive/$wal"
            Test-LabRestore
        } finally {
            try {Invoke-LabCompose logs --no-color --tail 60 | Select-String 'recovery stopping|redo done|archive recovery complete|FATAL|ERROR'} finally {Remove-Lab}
        }
    }
} finally {
    $env:PITR_PASS=$oldPass
    $env:TARGET_UTC=$oldTime
    Remove-Item -LiteralPath $blank.FullName
}
