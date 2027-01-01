# quvi-data (데이터 서버, 8199) 를 호스트 JVM 에서 띄운다. 처음 한 번은 꼭 띄워야 한다 — quring-agent 가 쓰는 quvi_* 표를 이것이 만든다.
. "$PSScriptRoot\env.ps1"
$jar = Find-Jar (Join-Path $QuviDir "quvi-data") "quvi-"
Write-Host "[quvi-data] $jar  →  http://localhost:$env:QUVI_PORT"
& java -Xmx2g "--add-opens=java.base/java.nio=ALL-UNNAMED" "-Djava.net.preferIPv4Stack=true" "-Dfile.encoding=UTF-8" -jar $jar
