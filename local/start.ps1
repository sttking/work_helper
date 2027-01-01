# 평소 쓰는 조합을 창으로 띄운다: quvi-data + quring-agent + quring-web + knowledge-mcp + llm-bridge.
# 사용: .\local\start.ps1              → 다섯 창 모두 (DB 질의·보고서까지 쓰는 기본 조합)
#       .\local\start.ps1 -NoData      → quvi-data 는 빼고 (git 지식 질문만 쓸 때; 메모리 1g 덜 쓴다)
#       .\local\start.ps1 -NoBridge    → llm-bridge 는 빼고 (진짜 LLM API 키를 등록해 둔 뒤)
param([switch]$NoData, [switch]$NoBridge)

$here = $PSScriptRoot
$repo = Split-Path $here
function Start-Window([string]$title, [string]$script) {
    Start-Process powershell -ArgumentList "-NoExit", "-ExecutionPolicy", "Bypass", "-Command", "`$host.UI.RawUI.WindowTitle='$title'; & '$script'"
}

if (-not (docker ps --format '{{.Names}}' | Select-String -Quiet '^quvi-postgres$')) {
    Write-Host "[start] quvi-postgres 컨테이너를 켠다"
    docker start quvi-postgres | Out-Null
    Start-Sleep -Seconds 3
}
if (-not $NoBridge) { Start-Window "llm-bridge 8050" (Join-Path $repo "llm-bridge\run.ps1") }
Start-Window "knowledge-mcp 8040" (Join-Path $repo "knowledge-mcp\run.ps1")
if (-not $NoData) { Start-Window "quvi-data 8199" "$here\run-data.ps1"; Start-Sleep -Seconds 15 }
Start-Window "quring-agent 8020" "$here\run-agent.ps1"
Start-Window "quring-web 8030" "$here\run-web.ps1"
Write-Host "[start] 창을 띄웠다. 40초쯤 뒤 http://localhost:8030 을 연다. 끄려면 각 창을 닫으면 된다."
Write-Host "[start] 브리지로 답하려면 Claude Code 에서 llm-bridge 폴더를 열고 'python bridge.py wait' 로 요청을 받는다 (llm-bridge\README.md)."
