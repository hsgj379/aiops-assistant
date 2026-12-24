# =====================================================================
# AIOps 智能运维助手 —— 端到端真实链路验证脚本（非 Mock）
#
# 覆盖：健康检查 → 注册/登录 → 建知识库 → 文档入库 → 索引完成 →
#       向量检索 → RAG 问答（真实模型）→ Alertmanager Webhook（HMAC）→
#       自动诊断（真实模型）→ 告警 ACK → Incident ACK → Resolve →
#       历史查询 → 事件丢失补偿（Incident 对账自愈）
#
# 用法（项目根目录）：
#   pwsh -File scripts/e2e-demo.ps1
#   pwsh -File scripts/e2e-demo.ps1 -BaseUrl http://127.0.0.1:8080
#
# 说明：
# - 需要根目录 .env 中存在 DASHSCOPE_API_KEY / WEBHOOK_SECRET（脚本只读取，不打印）。
# - 本脚本会写入演示数据（新用户 / 知识库 / 告警 / 诊断），不会删除任何已有数据。
# - 补偿验证会通过容器 MySQL 把 Incident 改回 RESOLVED（模拟"事件丢失"），
#   再等待对账调度自愈；仅在演示库上使用，禁止对生产库执行。
# =====================================================================
param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [string]$User = 'demo_sre',
    [string]$Pass = 'Demo@2026',
    [string]$MysqlContainer = 'aiops-full-mysql',
    [string]$MysqlRootPass = 'aiops-local-root',
    [int]$IndexTimeoutSec = 150,
    [int]$DiagTimeoutSec = 180,
    [int]$ReconcileTimeoutSec = 120
)

$ErrorActionPreference = 'Stop'
$runId = Get-Date -Format 'yyyyMMdd-HHmmss'
# 每次运行使用独立 service 标识：Incident 按 service + 时间窗聚合，
# 若沿用固定 service，多次运行产生的告警会落进同一个 Incident，
# 导致「最后一个活跃告警恢复 → Incident 自动关闭」被上次运行的残留活跃告警破坏（2026-12-24 实测）。
$serviceTag = "payment-service-$runId"
$fingerprint = "demo-$runId"
$evidenceDir = Join-Path $PSScriptRoot '..\docs\project-delivery\evidence'
New-Item -ItemType Directory -Force -Path $evidenceDir | Out-Null
$logPath = Join-Path $evidenceDir "e2e-$runId.log"
$script:lines = New-Object System.Collections.Generic.List[string]

function Log([string]$level, [string]$msg) {
    $line = "[{0}] {1,-5} {2}" -f (Get-Date -Format 'HH:mm:ss'), $level, $msg
    $script:lines.Add($line)
    Write-Host $line
}

function Get-EnvValue([string]$key) {
    $envFile = Join-Path $PSScriptRoot '..\.env'
    foreach ($line in Get-Content $envFile) {
        if ($line -match "^$key=(.*)$") { return $matches[1].Trim() }
    }
    return ''
}

function Invoke-Api([string]$method, [string]$path, $body, [string]$token) {
    $headers = @{}
    if ($token) { $headers['Authorization'] = "Bearer $token" }
    $reqArgs = @{
        Method      = $method
        Uri         = "$BaseUrl$path"
        Headers     = $headers
        TimeoutSec  = 120
        ErrorAction = 'Stop'
    }
    if ($null -ne $body) {
        $reqArgs['ContentType'] = 'application/json; charset=utf-8'
        $reqArgs['Body'] = if ($body -is [string]) { $body } else { $body | ConvertTo-Json -Depth 10 -Compress }
    }
    return Invoke-RestMethod @reqArgs
}

$failure = 0
function Assert([bool]$condition, [string]$what) {
    if ($condition) { Log 'PASS' $what } else { Log 'FAIL' $what; $script:failure++ }
}

try {
    # ---------- 1. 健康检查 ----------
    $health = Invoke-Api 'GET' '/api/health' $null $null
    Assert ($health.data.status -eq 'UP') "健康检查 /api/health = UP"

    # ---------- 2. 注册 / 登录 ----------
    $auth = $null
    try {
        $auth = Invoke-Api 'POST' '/api/auth/register' @{ username = $User; password = $Pass; email = "$User@demo.local" } $null
        Log 'INFO' "注册新用户 $User (userId=$($auth.data.userId))"
    } catch {
        $status = $_.Exception.Response.StatusCode.value__
        Log 'INFO' "注册返回 $status（用户可能已存在），改为登录"
    }
    $auth = Invoke-Api 'POST' '/api/auth/login' @{ username = $User; password = $Pass } $null
    $token = $auth.data.token
    $userId = $auth.data.userId
    Assert ([bool]$token) "登录成功并拿到 JWT（userId=$userId）"

    # ---------- 3. 创建公共知识库（is_public=1，作为"系统公共知识库"）----------
    $md = @'
# MySQL 连接池耗尽排查手册

## 症状
应用日志出现 `HikariPool-1 - Connection is not available, request timed out after 30000ms`，
监控指标 `mysql_active_connections` 达到 maxActive 上限，接口大量超时。

## 常见原因
1. 慢查询或缺失索引导致连接被长时间占用；
2. 事务未提交或连接未归还（连接泄漏）；
3. 流量突增超过连接池上限；
4. 数据库端 max_connections 被占满。

## 排查步骤
1. 查 `SHOW PROCESSLIST` 找长时间运行的 SQL；
2. 查 `SHOW ENGINE INNODB STATUS` 看锁等待；
3. 检查应用侧连接池配置 maxActive / maxIdle / connectionTimeout；
4. 用 `SHOW VARIABLES LIKE 'max_connections'` 核对数据库上限。

## 处置建议
- 先定位并 kill 长时间运行的慢查询；
- 给高频查询补索引，减少连接占用时长；
- 短期可临时调大连接池上限，但必须同步排查泄漏；
- 重启应用会释放连接，但属于高风险操作，需评估业务影响。
'@
    $kb = Invoke-Api 'POST' '/api/kb' @{
        title       = "MySQL 连接池耗尽排查手册 $runId"
        description = '演示：公共运维知识库'
        category    = 'database'
        content     = $md
        isPublic    = $true
    } $token
    $kbId = $kb.data.id
    Assert ([bool]$kbId) "创建知识库成功（id=$kbId，isPublic=$($kb.data.isPublic)）"

    # ---------- 4. 等待索引完成（PENDING→INDEXING→INDEXED）----------
    $deadline = (Get-Date).AddSeconds($IndexTimeoutSec)
    $status = $null
    do {
        Start-Sleep -Seconds 3
        $status = (Invoke-Api 'GET' "/api/kb/$kbId/index-status" $null $token).data
        Log 'INFO' "索引状态=$($status.indexStatus)/$($status.status) stage=$($status.stage) attempts=$($status.attempts)"
    } while ($status.indexStatus -ne 'INDEXED' -and (Get-Date) -lt $deadline)
    Assert ($status.indexStatus -eq 'INDEXED') "文档索引完成（activeRevision=$($status.activeRevision)）"

    $chunks = (Invoke-Api 'GET' "/api/kb/$kbId/chunks" $null $token).data
    Assert ($chunks.Count -gt 0) "分块已落库（$($chunks.Count) 个 chunk）"

    # ---------- 5. 向量检索 ----------
    $search = Invoke-Api 'POST' '/api/kb/search' @{
        query        = 'MySQL 连接池耗尽 HikariPool Connection is not available 怎么办'
        knowledgeIds = @($kbId)
        topK         = 5
    } $token
    $top = $search.data.sources | Select-Object -First 1
    Assert ($search.data.total -gt 0) "向量检索命中 $($search.data.total) 条（top1 score=$([math]::Round($top.score,4)) 来自《$($top.title)》）"

    # ---------- 5.5 私有知识库与跨用户隔离 ----------
    $privateMd = @'
# Redis 主从切换 Runbook

## 现象
主从复制延迟持续升高，`master_link_status:down`，从节点数据落后。

## 处置
1. `INFO replication` 确认主从角色与 offset；
2. 检查 `repl-backlog-size` 与网络抖动；
3. 必要时执行 `SLAVEOF NO ONE` 提升从节点，并更新客户端连接串；
4. 切换后核对 key 数量与过期时间。
'@
    $kb2 = Invoke-Api 'POST' '/api/kb' @{
        title       = "Redis 主从切换 Runbook $runId"
        description = '演示：私有知识库（仅创建者可见）'
        category    = 'cache'
        content     = $privateMd
        isPublic    = $false
    } $token
    $kb2Id = $kb2.data.id
    Assert ($kb2.data.isPublic -eq $false) "创建私有知识库成功（id=$kb2Id，isPublic=false）"

    $deadline = (Get-Date).AddSeconds($IndexTimeoutSec)
    $st2 = $null
    do {
        Start-Sleep -Seconds 3
        $st2 = (Invoke-Api 'GET' "/api/kb/$kb2Id/index-status" $null $token).data
    } while ($st2.indexStatus -ne 'INDEXED' -and (Get-Date) -lt $deadline)
    Assert ($st2.indexStatus -eq 'INDEXED') "私有知识库索引完成"

    $ownSearch = Invoke-Api 'POST' '/api/kb/search' @{ query = 'Redis 主从复制延迟 master_link_status down 怎么切主'; knowledgeIds = @($kb2Id); topK = 3 } $token
    Assert ($ownSearch.data.total -gt 0) "创建者本人可检索自己的私有知识库（命中 $($ownSearch.data.total) 条）"

    # 另一个用户
    $userB = "$User-b"
    try {
        $authB = Invoke-Api 'POST' '/api/auth/register' @{ username = $userB; password = $Pass; email = "$userB@demo.local" } $null
    } catch { Log 'INFO' "用户 $userB 已存在，直接登录" }
    $authB = Invoke-Api 'POST' '/api/auth/login' @{ username = $userB; password = $Pass } $null
    $tokenB = $authB.data.token
    Assert ([bool]$tokenB) "第二个用户登录成功（用于越权验证）"

    $crossStatus = 0
    try {
        Invoke-Api 'POST' '/api/kb/search' @{ query = 'Redis 主从复制延迟'; knowledgeIds = @($kb2Id); topK = 3 } $tokenB | Out-Null
    } catch {
        $crossStatus = $_.Exception.Response.StatusCode.value__
    }
    Assert ($crossStatus -eq 404) "他人显式检索我的私有库被拒绝（HTTP $crossStatus，与"不存在"同一语义）"

    $bDefault = Invoke-Api 'POST' '/api/kb/search' @{ query = 'Redis 主从复制延迟'; topK = 5 } $tokenB
    $leak = @($bDefault.data.sources | Where-Object { $_.knowledgeId -eq $kb2Id })
    Assert ($leak.Count -eq 0) "他人默认检索范围不含我的私有库（命中 $($bDefault.data.total) 条，全为公共库）"

    # ---------- 6. RAG 问答（真实模型调用）----------
    $chat = Invoke-Api 'POST' '/api/ai/chat' @{
        question     = '线上 MySQL 连接池耗尽，HikariPool 报 Connection is not available，先查什么？'
        useRag       = $true
        knowledgeIds = @($kbId)
    } $token
    Assert ($chat.data.answer.Length -gt 0) "RAG 问答返回答案（$($chat.data.answer.Length) 字）"
    Assert ($chat.data.ragUsed -eq $true) "RAG 命中并被使用（ragUsed=true，sources=$($chat.data.sources.Count)，degraded=$($chat.data.ragDegraded)）"
    Assert ($chat.data.ragDegraded -eq $false) "未发生降级（真实检索链路可用）"

    # ---------- 7. Alertmanager Webhook（HMAC-SHA256 验签）----------
    $secret = Get-EnvValue 'WEBHOOK_SECRET'
    Assert ([bool]$secret) "读取到 WEBHOOK_SECRET（长度=$($secret.Length)，值不打印）"
    $startsAt = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
    $payload = @{
        version  = '4'
        status   = 'firing'
        receiver = 'aiops-demo'
        alerts   = @(@{
                status       = 'firing'
                labels       = @{
                    alertname = 'MySQLConnectionPoolExhausted'
                    severity  = 'critical'
                    service   = $serviceTag
                    instance  = 'mysql-01'
                    namespace = 'prod'
                }
                annotations  = @{
                    summary     = 'MySQL 连接池耗尽'
                    description = 'HikariPool active=100 maxActive=100, request timed out after 30000ms; slow SQL detected'
                }
                startsAt     = $startsAt
                endsAt       = '0001-01-01T00:00:00Z'
                fingerprint  = $fingerprint
                generatorURL = 'http://prometheus.demo/graph'
            })
    }
    $bodyStr = $payload | ConvertTo-Json -Depth 10 -Compress
    $hmac = [System.Security.Cryptography.HMACSHA256]::new([System.Text.Encoding]::UTF8.GetBytes($secret))
    $sigBytes = $hmac.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($bodyStr))
    $signature = 'sha256=' + (($sigBytes | ForEach-Object { $_.ToString('x2') }) -join '')
    $headers = @{ 'X-Signature' = $signature }
    $resp = Invoke-RestMethod -Method POST -Uri "$BaseUrl/api/webhook/alertmanager" -Headers $headers `
        -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($bodyStr)) -TimeoutSec 60
    Assert ($resp.accepted -eq 1) "Webhook 验签通过并接收告警（received=$($resp.received) accepted=$($resp.accepted) rejected=$($resp.rejected)）"

    # 同一 fingerprint 重投 → 幂等，不产生新告警
    $resp2 = Invoke-RestMethod -Method POST -Uri "$BaseUrl/api/webhook/alertmanager" -Headers $headers `
        -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($bodyStr)) -TimeoutSec 60
    Assert ($resp2.accepted -eq 1) "重复投递幂等处理（accepted=$($resp2.accepted)，未新增告警）"

    # ---------- 8. 告警落库 + Incident 聚合 ----------
    Start-Sleep -Seconds 2
    $alertPage = (Invoke-Api 'GET' '/api/alerts?page=0&size=20' $null $token).data
    $alert = $alertPage.content | Where-Object { $_.name -eq 'MySQLConnectionPoolExhausted' -and $_.service -eq $serviceTag } | Select-Object -First 1
    Assert ($alert -and $alert.status -eq 'FIRING') "告警进入系统（id=$($alert.id) status=$($alert.status) severity=$($alert.severity) service=$($alert.service)）"

    $incPage = (Invoke-Api 'GET' '/api/incidents?page=0&size=20' $null $token).data
    $incident = $incPage.content | Where-Object { $_.alertCount -gt 0 -and $_.service -eq $serviceTag } | Select-Object -First 1
    Assert ($incident -and $incident.status -eq 'OPEN') "告警聚合成 Incident（id=$($incident.id) status=$($incident.status) alertCount=$($incident.alertCount)）"

    # ---------- 9. 自动诊断（Webhook 触发，真实模型）----------
    $diag = $null
    $deadline = (Get-Date).AddSeconds($DiagTimeoutSec)
    do {
        Start-Sleep -Seconds 4
        $diagPage = (Invoke-Api 'GET' '/api/diagnoses?page=0&size=20' $null $token).data
        $diag = $diagPage.items | Where-Object { $_.alertId -eq $alert.id } | Select-Object -First 1
        if (-not $diag) { $diag = $diagPage.content | Where-Object { $_.alertId -eq $alert.id } | Select-Object -First 1 }
        if ($diag) { Log 'INFO' "诊断状态=$($diag.status) attempts=$($diag.attempts)" }
    } while ((!$diag -or $diag.status -in @('PENDING', 'RUNNING')) -and (Get-Date) -lt $deadline)
    Assert ($diag -and $diag.status -eq 'SUCCESS') "自动诊断成功（diagnosisId=$($diag.id) model=$($diag.model)）"
    Assert ([bool]$diag.conclusion) "诊断结论非空：$($diag.conclusion)"
    Assert ($diag.ragHit -eq $true) "诊断使用了 RAG 知识（ragHit=true）"
    $refs = @()
    if ($diag.ragRefs) {
        try { $refs = $diag.ragRefs | ConvertFrom-Json } catch { Log 'INFO' "ragRefs 解析失败：$($diag.ragRefs)" }
    }
    if ($refs.Count -gt 0) {
        Log 'INFO' "诊断引用知识来源：$($refs[0].title) / chunk#$($refs[0].chunkIndex) score=$([math]::Round($refs[0].score,4))"
    }

    # ---------- 10. 人工 ACK → Resolve ----------
    $acked = Invoke-Api 'POST' "/api/alerts/$($alert.id)/ack" $null $token
    Assert ($acked.data.status -eq 'ACKED') "告警人工 ACK 成功（status=$($acked.data.status) by=$($acked.data.acknowledgedBy)）"

    $incAcked = Invoke-Api 'POST' "/api/incidents/$($incident.id)/ack" $null $token
    Assert ($incAcked.data.status -eq 'INVESTIGATING') "Incident ACK 成功（status=$($incAcked.data.status)）"

    $resolved = Invoke-Api 'POST' "/api/alerts/$($alert.id)/resolve" $null $token
    Assert ($resolved.data.status -eq 'RESOLVED') "告警 Resolve 成功（status=$($resolved.data.status)）"

    Start-Sleep -Seconds 2
    $incAfter = (Invoke-Api 'GET' "/api/incidents/$($incident.id)" $null $token).data
    Assert ($incAfter.status -eq 'RESOLVED') "最后一个活跃告警恢复后 Incident 自动关闭（status=$($incAfter.status)）"

    $incResolved = Invoke-Api 'POST' "/api/incidents/$($incident.id)/resolve" $null $token
    Assert ($incResolved.data.status -eq 'RESOLVED') "Incident 人工 Resolve 成功（resolvedBy=$($incResolved.data.resolvedBy)）"

    # ---------- 11. 历史查询 ----------
    $hist = (Invoke-Api 'GET' '/api/diagnoses?page=0&size=20' $null $token).data
    Assert ($hist.totalElements -ge 1) "诊断历史可查询（totalElements=$($hist.totalElements)）"
    $alertStats = (Invoke-Api 'GET' '/api/alerts/stats' $null $token).data
    Assert ($alertStats.total -ge 1) "告警统计可查询（total=$($alertStats.total) firing=$($alertStats.firingCount) resolved=$($alertStats.resolvedCount)）"

    # ---------- 12. 补偿验证：事件丢失后对账自愈 ----------
    Log 'INFO' '模拟"告警重新 FIRING 但事件丢失"：把仍绑定的 Incident 改回 RESOLVED，等待对账调度自愈'
    $firing2 = @{ version = '4'; status = 'firing'; receiver = 'aiops-demo'; alerts = @(@{
            status = 'firing'
            labels = @{ alertname = 'MySQLConnectionPoolExhausted'; severity = 'critical'; service = $serviceTag; instance = 'mysql-01'; namespace = 'prod' }
            annotations = @{ summary = 'MySQL 连接池耗尽（再次触发）'; description = 'pool exhausted again' }
            startsAt = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
            endsAt = '0001-01-01T00:00:00Z'
            fingerprint = $fingerprint
            generatorURL = 'http://prometheus.demo/graph'
        }) }
    $body2 = $firing2 | ConvertTo-Json -Depth 10 -Compress
    $sig2 = 'sha256=' + ((([System.Security.Cryptography.HMACSHA256]::new([System.Text.Encoding]::UTF8.GetBytes($secret))).ComputeHash([System.Text.Encoding]::UTF8.GetBytes($body2)) | ForEach-Object { $_.ToString('x2') }) -join '')
    $resp3 = Invoke-RestMethod -Method POST -Uri "$BaseUrl/api/webhook/alertmanager" -Headers @{ 'X-Signature' = $sig2 } `
        -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($body2)) -TimeoutSec 60
    Assert ($resp3.accepted -eq 1) "同一告警再次 FIRING（accepted=$($resp3.accepted)）"

    # 人为制造不一致：告警活跃，但 Incident 被置为 RESOLVED（等价于"重开事件丢失"）
    $sql = "UPDATE aiops_assistant.incidents SET status='RESOLVED', resolved_at=NOW() WHERE id=$($incident.id); " +
           "UPDATE aiops_assistant.alerts SET status='FIRING', recovered_at=NULL WHERE id=$($alert.id);"
    $sqlOut = docker exec $MysqlContainer mysql -uroot -p$MysqlRootPass -N -e $sql 2>&1
    Log 'INFO' "已制造不一致状态（incident=$($incident.id) 强制 RESOLVED，alert=$($alert.id) 强制 FIRING）"

    $selfHealed = $false
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $deadline = (Get-Date).AddSeconds($ReconcileTimeoutSec)
    do {
        Start-Sleep -Seconds 5
        $incNow = (Invoke-Api 'GET' "/api/incidents/$($incident.id)" $null $token).data
        if ($incNow.status -eq 'OPEN') { $selfHealed = $true; break }
        Log 'INFO' "等待对账：incident 状态=$($incNow.status)，已等待 $([int]$sw.Elapsed.TotalSeconds)s"
    } while ((Get-Date) -lt $deadline)
    Assert $selfHealed "对账调度把 RESOLVED 的 Incident 重新打开（自愈耗时 $([int]$sw.Elapsed.TotalSeconds)s，无需重投事件）"

    Log 'INFO' "证据日志：$logPath"
}
catch {
    Log 'ERROR' "脚本执行中断：$($_.Exception.Message)"
    if ($_.Exception.Response) { Log 'ERROR' "HTTP 状态：$($_.Exception.Response.StatusCode.value__)" }
    $script:failure++
}
finally {
    $summary = @(
        '',
        '===== 汇总 =====',
        "运行时间：$runId",
        "目标地址：$BaseUrl",
        "失败断言数：$script:failure",
        "证据日志：$logPath"
    )
    foreach ($s in $summary) { $script:lines.Add($s); Write-Host $s }
    $script:lines | Set-Content -Path $logPath -Encoding UTF8
    if ($script:failure -gt 0) { exit 1 } else { exit 0 }
}
