# 真实数据库冒烟：启动应用后逐项验证关键契约（默认面向本机 docker compose 栈）
#
#   pwsh -File scripts/smoke.ps1 -Base http://127.0.0.1:8090 -Password 'demo1234'
#
# 前置条件：应用已启动，且 DEMO_DATA_ENABLED=true（需要 demo 账户）。
# 覆盖：健康检查、OpenAPI、匿名 401、登录/当前用户、书架数组与分页、拼音前缀搜索、
#       书架 CRUD + ETag/If-Match(412)、馆藏 CRUD（admin）、电子书匿名读、注册、
#       普通用户写馆藏 403、logout-all、X-Request-Id 回显、安全响应头、metrics 权限、参数校验 400。
# 退出码：0 全部通过；1 有失败项。输出为逐项结果与 JSON 摘要。

param(
    [string]$Base = "http://127.0.0.1:8090",
    [string]$Username = "demo",
    [string]$Password = "demo1234"
)

$ErrorActionPreference = "Continue"
$results = New-Object System.Collections.ArrayList
function Step($name, $ok, $detail) { [void]$script:results.Add([pscustomobject]@{ Step = $name; OK = [bool]$ok; Detail = "$detail" }) }
function U($path) { return ($Base + $path) }

try { $h = Invoke-RestMethod -Uri (U "/actuator/health"); Step "health" ($h.status -eq "UP") ("status=" + $h.status) } catch { Step "health" $false $_.Exception.Message }

try { $o = Invoke-RestMethod -Uri (U "/v3/api-docs"); Step "openapi" ($o.openapi -like "3*") ("openapi=" + $o.openapi + " paths=" + ($o.paths.PSObject.Properties.Name).Count) } catch { Step "openapi" $false $_.Exception.Message }

try { Invoke-RestMethod -Uri (U "/api/books") -TimeoutSec 5 | Out-Null; Step "anon-401" $false "no 401" } catch { $c = $_.Exception.Response.StatusCode.value__; Step "anon-401" ($c -eq 401) ("http=" + $c) }

$tok = $null
try {
    $body = "{`"username`":`"$Username`",`"password`":`"$Password`"}"
    $r = Invoke-WebRequest -Method Post -Uri (U "/api/auth/login") -ContentType "application/json" -Body $body
    $tok = ($r.Content | ConvertFrom-Json).token
    Step "login" ([bool]$tok) ("http=" + $r.StatusCode + " tokenLen=" + $tok.Length)
} catch { Step "login" $false $_.Exception.Message }
$H = @{ Authorization = ("Bearer " + $tok) }

try { $me = Invoke-RestMethod -Uri (U "/api/auth/me") -Headers $H; Step "me" ($me.username -eq $Username) ("role=" + $me.role) } catch { Step "me" $false $_.Exception.Message }

try { $b = Invoke-RestMethod -Uri (U "/api/books") -Headers $H; Step "books-array" ((@($b).Count) -ge 1) ("count=" + @($b).Count) } catch { Step "books-array" $false $_.Exception.Message }

try { $pg = Invoke-RestMethod -Uri (U "/api/books?page=1&size=5") -Headers $H; Step "books-paged" ($null -ne $pg.total -and @($pg.items).Count -le 5) ("total=" + $pg.total + " size=" + $pg.size + " totalPages=" + $pg.totalPages) } catch { Step "books-paged" $false $_.Exception.Message }

try { $qr = Invoke-RestMethod -Uri (U "/api/books?page=1&size=20&q=xiao") -Headers $H; Step "books-prefix-q" ($null -ne $qr.total) ("total=" + $qr.total) } catch { Step "books-prefix-q" $false $_.Exception.Message }

$newId = $null
try {
    $c = Invoke-WebRequest -Method Post -Uri (U "/api/books") -Headers $H -ContentType "application/json" -Body '{"title":"Smoke Book","author":"Smoke","category":"计算机","status":"want","rating":4,"palette":"forest","note":"smoke"}'
    $newId = ($c.Content | ConvertFrom-Json).id
    Step "create-book" ($c.StatusCode -eq 201 -and [bool]$newId) ("http=" + $c.StatusCode)
} catch { Step "create-book" $false $_.Exception.Message }

if ($newId) {
    try {
        $u1 = Invoke-WebRequest -Method Put -Uri (U ("/api/books/" + $newId)) -Headers $H -ContentType "application/json" -Body '{"title":"Smoke Book","author":"Smoke","category":"计算机","status":"reading","rating":5,"palette":"forest","note":"smoke2"}'
        $etag = $u1.Headers["ETag"]
        Step "update-etag" ($u1.StatusCode -eq 200 -and [bool]$etag) ("ETag=" + $etag)
        $h412 = $H.Clone(); $h412["If-Match"] = '"999"'
        try {
            Invoke-WebRequest -Method Put -Uri (U ("/api/books/" + $newId)) -Headers $h412 -ContentType "application/json" -Body '{"title":"Smoke Book","author":"Smoke","category":"计算机","status":"reading","rating":5,"palette":"forest","note":"x"}' | Out-Null
            Step "if-match-412" $false "no 412"
        } catch { $c2 = $_.Exception.Response.StatusCode.value__; Step "if-match-412" ($c2 -eq 412) ("http=" + $c2) }
    } catch { Step "update-etag" $false $_.Exception.Message }
    try { $d = Invoke-WebRequest -Method Delete -Uri (U ("/api/books/" + $newId)) -Headers $H; Step "delete-book" ($d.StatusCode -eq 204) ("http=" + $d.StatusCode) } catch { Step "delete-book" $false $_.Exception.Message }
}

try { $cat = Invoke-RestMethod -Uri (U "/api/catalog/books?page=1&size=5") -Headers $H; Step "catalog-list" ($null -ne $cat) ("count=" + @($cat).Count) } catch { Step "catalog-list" $false $_.Exception.Message }

$catId = $null
try {
    $cc = Invoke-WebRequest -Method Post -Uri (U "/api/catalog/books") -Headers $H -ContentType "application/json" -Body '{"title":"Catalog Smoke","author":"Smoke","category":"文学","isbn":"9787111111111","price":39.5,"stock":3}'
    $catId = ($cc.Content | ConvertFrom-Json).id
    Step "catalog-create-admin" ($cc.StatusCode -eq 201) ("http=" + $cc.StatusCode)
} catch { Step "catalog-create-admin" $false $_.Exception.Message }
if ($catId) { try { $dd = Invoke-WebRequest -Method Delete -Uri (U ("/api/catalog/books/" + $catId)) -Headers $H; Step "catalog-delete" ($dd.StatusCode -eq 204) ("http=" + $dd.StatusCode) } catch { Step "catalog-delete" $false $_.Exception.Message } }

try { $eb = Invoke-RestMethod -Uri (U "/api/ebooks"); Step "ebooks-anon" (@($eb).Count -ge 3) ("count=" + @($eb).Count) } catch { Step "ebooks-anon" $false $_.Exception.Message }

$tok2 = $null
try {
    $uname = "smoke" + (Get-Random -Maximum 999999)
    $rb = "{`"username`":`"$uname`",`"password`":`"Smoke#2027a`",`"displayName`":`"Smoke`"}"
    $rr = Invoke-WebRequest -Method Post -Uri (U "/api/auth/register") -ContentType "application/json" -Body $rb
    $tok2 = ($rr.Content | ConvertFrom-Json).token
    Step "register" ($rr.StatusCode -eq 201 -and [bool]$tok2) ("user=" + $uname)
} catch { Step "register" $false $_.Exception.Message }
if ($tok2) {
    try {
        Invoke-WebRequest -Method Post -Uri (U "/api/catalog/books") -Headers @{ Authorization = ("Bearer " + $tok2) } -ContentType "application/json" -Body '{"title":"X","author":"Y","category":"文学","isbn":"9787111111112","price":10,"stock":1}' | Out-Null
        Step "reader-403" $false "no 403"
    } catch { $c3 = $_.Exception.Response.StatusCode.value__; Step "reader-403" ($c3 -eq 403) ("http=" + $c3) }
    try { $lo = Invoke-WebRequest -Method Post -Uri (U "/api/auth/logout-all") -Headers @{ Authorization = ("Bearer " + $tok2) }; Step "logout-all" ($lo.StatusCode -eq 200) ("http=" + $lo.StatusCode) } catch { Step "logout-all" $false $_.Exception.Message }
}

try { $ri = Invoke-WebRequest -Uri (U "/actuator/health") -Headers @{ "X-Request-Id" = "smoke-req-001" }; Step "request-id-echo" ($ri.Headers["X-Request-Id"] -eq "smoke-req-001") ("echo=" + $ri.Headers["X-Request-Id"]) } catch { Step "request-id-echo" $false $_.Exception.Message }

try {
    $sh = Invoke-WebRequest -Uri (U "/actuator/health")
    $need = @("X-Content-Type-Options", "X-Frame-Options", "Cache-Control", "Referrer-Policy", "Content-Security-Policy")
    $miss = @()
    foreach ($n in $need) { if (-not $sh.Headers[$n]) { $miss += $n } }
    Step "security-headers" ($miss.Count -eq 0) ("missing=" + ($miss -join ","))
} catch { Step "security-headers" $false $_.Exception.Message }

try { $m = Invoke-RestMethod -Uri (U "/actuator/metrics") -Headers $H; Step "metrics-admin" ($null -ne $m.names) ("names=" + $m.names.Count) } catch { Step "metrics-admin" $false $_.Exception.Message }

try { Invoke-RestMethod -Uri (U "/actuator/metrics") | Out-Null; Step "metrics-anon-401" $false "no 401" } catch { $c4 = $_.Exception.Response.StatusCode.value__; Step "metrics-anon-401" ($c4 -eq 401) ("http=" + $c4) }

try { Invoke-RestMethod -Uri (U "/api/books?page=0&size=5") -Headers $H | Out-Null; Step "bad-page-400" $false "no 400" } catch { $c5 = $_.Exception.Response.StatusCode.value__; Step "bad-page-400" ($c5 -eq 400) ("http=" + $c5) }

$pass = ($results | Where-Object { $_.OK }).Count
$fail = ($results | Where-Object { -not $_.OK }).Count
$results | Format-Table -AutoSize | Out-String -Width 200 | Write-Output
"PASS=$pass FAIL=$fail"
if ($fail -gt 0) { $results | Where-Object { -not $_.OK } | ConvertTo-Json -Depth 3 | Write-Output; exit 1 }
exit 0
