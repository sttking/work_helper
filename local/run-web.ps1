# quring-web (화면, 8030) 를 호스트 JVM 에서 띄운다. 브라우저는 http://localhost:8030 만 연다.
. "$PSScriptRoot\env.ps1"
$jar = Find-Jar (Join-Path $QuviDir "quvi-web") "quvi-web-"
Write-Host "[quring-web] $jar  →  http://localhost:$env:QUVI_WEB_PORT  (agent $env:QUVI_WEB_AGENT_URL)"
& java -Xmx768m "-Djava.net.preferIPv4Stack=true" "-Dfile.encoding=UTF-8" -jar $jar
