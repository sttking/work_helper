# 평소 쓰는 조합을 창으로 띄운다: quvi-data + quring-agent + quring-web + knowledge-mcp + llm-bridge.
# 사용: .\local\start.ps1              → 다섯 창 모두 (DB 질의·보고서까지 쓰는 기본 조합)
#       .\local\start.ps1 -NoData      → quvi-data 는 빼고 (git 지식 질문만 쓸 때; 메모리 1g 덜 쓴다)
#       .\local\start.ps1 -NoBridge    → llm-bridge 는 빼고 (진짜 LLM API 키를 등록해 둔 뒤)
#       .\local\start.ps1 -Hidden      → 창을 숨기고 띄운다 (자동 시작용; 로그는 local\logs\*.log)
# .env.local 의 QUVI_PG_CONTAINER (기본 quvi-postgres) 가 Docker 컨테이너 이름이다. 내 DB 컨테이너를 같이 쓰면 그 이름을, 컨테이너가 없으면 none.
param([switch]$NoData, [switch]$NoBridge, [switch]$Hidden)

$here = $PSScriptRoot
$repo = Split-Path $here
$logs = Join-Path $here "logs"
New-Item -ItemType Directory -Force $logs | Out-Null

$pgContainer = "quvi-postgres"
$envFile = Join-Path $here ".env.local"
if (Test-Path $envFile) {
    $m = Get-Content $envFile | Where-Object { $_ -match '^\s*QUVI_PG_CONTAINER\s*=\s*(.+)$' } | Select-Object -First 1
    if ($m -and $m -match '=\s*(.+)$') { $pgContainer = $Matches[1].Trim() }
}

function Start-Window([string]$title, [string]$script) {
    $name = ($title -split ' ')[0]
    if ($Hidden) {
        Start-Process powershell -WindowStyle Hidden -ArgumentList "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command",
            "& '$script' *>> '$logs\$name.log'"
    } else {
        Start-Process powershell -ArgumentList "-NoExit", "-ExecutionPolicy", "Bypass", "-Command", "`$host.UI.RawUI.WindowTitle='$title'; & '$script'"
    }
}

if ($pgContainer -and $pgContainer -ne "none") {
    $running = docker ps --format '{{.Names}}' | Select-String -Quiet "^$([regex]::Escape($pgContainer))$"
    if (-not $running) {
        Write-Host "[start] $pgContainer 컨테이너를 켠다"
        docker start $pgContainer | Out-Null
        Start-Sleep -Seconds 3
    }
}
if (-not $NoBridge) { Start-Window "llm-bridge 8050" (Join-Path $repo "llm-bridge\run.ps1") }
Start-Window "knowledge-mcp 8040" (Join-Path $repo "knowledge-mcp\run.ps1")
if (-not $NoData) { Start-Window "quvi-data 8199" "$here\run-data.ps1"; Start-Sleep -Seconds 15 }
Start-Window "quring-agent 8020" "$here\run-agent.ps1"
Start-Window "quring-web 8030" "$here\run-web.ps1"
Write-Host "[start] 띄웠다. 40초쯤 뒤 http://localhost:8030 을 연다. 끄려면 .\local\stop.ps1 (또는 각 창을 닫는다)."
if (-not $NoBridge) { Write-Host "[start] 브리지로 답하려면 Claude Code 에서 llm-bridge 폴더를 열고 'python bridge.py wait' 로 요청을 받는다 (llm-bridge\README.md)." }
