# quvi-data (데이터 서버, 8199) 를 호스트 JVM 에서 띄운다. 처음 한 번은 꼭 띄워야 한다 — quring-agent 가 쓰는 quvi_* 표를 이것이 만든다.
# 스키마가 만들어진 뒤에는 데이터(SQL) 도구를 쓸 때만 띄우면 된다 — 채팅·보고서·트리거·공지·MCP 는 agent + web 만으로 돈다.
. "$PSScriptRoot\env.ps1"
$jar = Find-Jar (Join-Path $QuviDir "quvi-data") "quvi-"
Write-Host "[quvi-data] $jar  →  http://localhost:$env:QUVI_PORT"
$xmx = if ($env:QUVI_DATA_XMX) { $env:QUVI_DATA_XMX } else { "1g" }
& java "-Xmx$xmx" "-XX:+UseSerialGC" "-XX:MaxMetaspaceSize=256m" "--add-opens=java.base/java.nio=ALL-UNNAMED" "-Djava.net.preferIPv4Stack=true" "-Dfile.encoding=UTF-8" -jar $jar
