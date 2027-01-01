# quring-agent (대화 에이전트, 8020) 를 호스트 JVM 에서 띄운다. quvi-data 가 DB 스키마를 만든 뒤여야 기동한다.
. "$PSScriptRoot\env.ps1"
New-Item -ItemType Directory -Force $env:QUVI_AGENT_WORKSPACE_DIR, $env:QUVI_AGENT_CREDENTIALS_POOL_ROOT | Out-Null
$jar = Find-Jar (Join-Path $QuviDir "quvi-agent") "quvi-agent-"
Write-Host "[quring-agent] $jar  →  http://localhost:$env:QUVI_AGENT_PORT  (issuer $env:QUVI_AGENT_ISSUER_URL)"
& java -Xmx2g "-Djava.net.preferIPv4Stack=true" "-Dfile.encoding=UTF-8" -jar $jar
