param(
    [string]$BaseUrl = 'http://127.0.0.1:18080',
    [string]$Username = 'manager',
    [string]$Password = 'Manager123!'
)

$ErrorActionPreference = 'Stop'
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
Invoke-RestMethod -Uri "$BaseUrl/auth/login" -Method Post -WebSession $session `
    -ContentType 'application/json; charset=utf-8' `
    -Body (@{ username = $Username; password = $Password } | ConvertTo-Json) | Out-Null

$documents = @(
    @{
        source = '志愿者活动安全手册'
        content = '户外志愿服务活动必须提前准备应急联系人、急救包和雨具。参加志愿服务的同学要按时签到，遇到恶劣天气应立即停止活动。'
        metadata = @{ category = 'volunteer'; topic = 'safety'; tags = @('志愿者', '安全', '应急') }
    },
    @{
        source = '志愿服务签到规范'
        content = '志愿者到达集合地点后应完成签到，离场前完成签退。迟到同学需要联系活动负责人说明情况，请假应在活动开始前提交并由负责人确认。'
        metadata = @{ category = 'volunteer'; topic = 'attendance'; tags = @('志愿者', '签到', '请假') }
    },
    @{
        source = '志愿者报名与集合流程'
        content = '志愿者报名时需要填写姓名、联系方式和可参加时段。报名审核通过后，按照通知到达集合地点，领取岗位说明、工作证和服务物资。'
        metadata = @{ category = 'volunteer'; topic = 'registration'; tags = @('志愿者', '报名', '集合') }
    },
    @{
        source = '校园志愿服务活动策划指南'
        content = '策划校园志愿服务应先确认服务对象、活动目标、人员分工和安全边界，再准备物资、签到表、应急预案以及活动结束后的复盘记录。'
        metadata = @{ category = 'volunteer'; topic = 'planning'; tags = @('志愿者', '策划', '校园') }
    },
    @{
        source = '志愿服务应急联络与天气处置'
        content = '志愿服务开始前应确认负责人和应急联系人电话。遇到暴雨、雷电、道路积水或人员受伤时，应立即暂停活动、清点人数并按照预案转移。'
        metadata = @{ category = 'volunteer'; topic = 'emergency'; tags = @('志愿者', '天气', '应急') }
    },
    @{
        source = '志愿服务时长认证说明'
        content = '志愿者的服务时长以签到、签退和负责人确认记录为准。活动结束后由负责人审核服务内容，审核通过后生成志愿服务时长证明。'
        metadata = @{ category = 'volunteer'; topic = 'certificate'; tags = @('志愿者', '时长', '认证') }
    }
)

$existing = (Invoke-RestMethod -Uri "$BaseUrl/knowledge/documents" -WebSession $session).documents
$existingSources = @{}
foreach ($item in $existing) { $existingSources[[string]$item.source] = $true }

$added = 0
foreach ($document in $documents) {
    if ($existingSources.ContainsKey($document.source)) { continue }
    $body = $document | ConvertTo-Json -Depth 6 -Compress
    Invoke-RestMethod -Uri "$BaseUrl/knowledge/documents" -Method Post -WebSession $session `
        -ContentType 'application/json; charset=utf-8' -Body $body | Out-Null
    $added++
}

$indexed = Invoke-RestMethod -Uri "$BaseUrl/api/search/reindex" -Method Post -WebSession $session
[pscustomobject]@{
    added = $added
    knowledge_documents = $indexed.knowledge_documents
    indexed_chunks = $indexed.indexed_chunks
    embedding_failures = $indexed.embedding_failures
} | Format-List
