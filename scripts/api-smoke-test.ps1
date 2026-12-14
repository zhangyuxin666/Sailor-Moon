# 活动管家接口冒烟测试
# 用法：
#   .\api-smoke-test.ps1
#   .\api-smoke-test.ps1 -BaseUrl http://127.0.0.1:18080 -Username admin -Password Admin@12345
#   .\api-smoke-test.ps1 -Bootstrap        # 数据库为空时，先创建首个管理员
param(
    [string]$BaseUrl = "http://127.0.0.1:8080",
    [string]$Username = "admin",
    [string]$Password = "Admin@12345",
    [string]$OrgName = "测试组织",
    [switch]$Bootstrap
)

$ErrorActionPreference = "Stop"
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession

function Show-Step($name, $ok, $detail) {
    $flag = if ($ok) { "[PASS]" } else { "[FAIL]" }
    $color = if ($ok) { "Green" } else { "Red" }
    Write-Host ("{0} {1}" -f $flag, $name) -ForegroundColor $color
    if ($detail) { Write-Host ("      " + $detail) -ForegroundColor DarkGray }
}

function Call-Api($method, $path, $body) {
    $uri = "$BaseUrl$path"
    $args = @{
        Uri                = $uri
        Method             = $method
        WebSession         = $session
        UseBasicParsing    = $true
        TimeoutSec         = 20
        SkipHttpErrorCheck = $true
    }
    if ($null -ne $body) {
        $args["Body"] = ($body | ConvertTo-Json -Depth 10)
        $args["ContentType"] = "application/json"
    }
    $resp = Invoke-WebRequest @args
    return @{ Code = [int]$resp.StatusCode; Body = $resp.Content }
}

Write-Host "== 活动管家接口冒烟测试 ==" -ForegroundColor Cyan
Write-Host "BaseUrl: $BaseUrl`n"

# 1. 健康检查
$r = Call-Api "GET" "/health/ready" $null
Show-Step "GET /health/ready" ($r.Code -eq 200) "status=$($r.Code)"
if ($r.Code -ne 200) {
    Write-Host "服务未启动或未就绪。请先在项目根目录执行：start.bat" -ForegroundColor Yellow
    exit 1
}

# 2. 认证状态
$r = Call-Api "GET" "/auth/status" $null
Show-Step "GET /auth/status" ($r.Code -eq 200) $r.Body
$status = $null
try { $status = $r.Body | ConvertFrom-Json } catch { }

# 3. 初始化（可选）
if ($Bootstrap) {
    $payload = @{ username = $Username; displayName = "管理员"; password = $Password; organizationName = $OrgName; acceptPrivacy = $true }
    $r = Call-Api "POST" "/auth/bootstrap" $payload
    Show-Step "POST /auth/bootstrap" ($r.Code -lt 300) $r.Body
}

# 4. 登录
$payload = @{ username = $Username; password = $Password }
$r = Call-Api "POST" "/auth/login" $payload
Show-Step "POST /auth/login" ($r.Code -eq 200) $r.Body
if ($r.Code -ne 200) {
    Write-Host "登录失败。数据库为空时请加 -Bootstrap 参数，或用已存在的账号。" -ForegroundColor Yellow
    exit 1
}
$login = $r.Body | ConvertFrom-Json
$accountId = $login.account_id
$forceChange = $login.force_password_change
if ($forceChange -gt 0) {
    Write-Host "注意：该账号需要先改密（force_password_change=$forceChange），业务接口会返回 403。" -ForegroundColor Yellow
}

# 5. 受保护接口（依赖 Cookie：activity_session）
$checks = @(
    @{ Name = "GET /portal/dashboard"; Path = "/portal/dashboard" },
    @{ Name = "GET /portal/activities"; Path = "/portal/activities" },
    @{ Name = "GET /classes/qq-bindings"; Path = "/classes/qq-bindings" },
    @{ Name = "GET /business-templates"; Path = "/business-templates" },
    @{ Name = "GET /notifications"; Path = "/notifications" },
    @{ Name = "GET /analytics/overview"; Path = "/analytics/overview" }
)
foreach ($c in $checks) {
    $r = Call-Api "GET" $c.Path $null
    $preview = if ($r.Body.Length -gt 160) { $r.Body.Substring(0, 160) + "..." } else { $r.Body }
    Show-Step $c.Name ($r.Code -eq 200) "status=$($r.Code) $preview"
}

# 6. 写操作示例：创建班级
$payload = @{ name = "测试班级-$(Get-Date -Format 'MMddHHmmss')" }
$r = Call-Api "POST" "/classes" $payload
Show-Step "POST /classes" ($r.Code -lt 300) "status=$($r.Code) $($r.Body)"

# 7. 写操作示例：创建活动（202 异步，依赖 AI 服务）
$payload = @{ text = "下周五举办班级分享会"; publishToQq = $false }
$r = Call-Api "POST" "/activities" $payload
Show-Step "POST /activities" ($r.Code -lt 300) "status=$($r.Code) $($r.Body)"
$created = $null
try { $created = $r.Body | ConvertFrom-Json } catch { }
if ($created -and $created.run_id) {
    $r2 = Call-Api "GET" "/runs/$($created.run_id)" $null
    Show-Step "GET /runs/{runId}" ($r2.Code -eq 200) "status=$($r2.Code)"
}

# 8. 退出
$r = Call-Api "POST" "/auth/logout" $null
Show-Step "POST /auth/logout" ($r.Code -eq 200) "status=$($r.Code)"

Write-Host "`n== 冒烟测试结束 ==" -ForegroundColor Cyan
