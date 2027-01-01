# quvi 자체 DB(계정·대화·설정·Semantic Layer) 를 파일로 덤프한다 — 다른 PC 로 옮길 때. 사용: .\local\db-dump.ps1 [-Out 경로]
# 컨테이너 이름은 .env.local 의 QUVI_PG_CONTAINER(기본 quvi-postgres), DB 이름은 QUVI_DB_URL 의 끝(기본 quvi).
# 함정: 덤프만으로는 부족하다 — 같이 가져가야 하는 것: .env.local 의 QUVI_AT_REST_KEY (봉인된 비밀을 여는 키) 와 local\data\keys (DB Source 비밀번호 키).
param([string]$Out = "")

. "$PSScriptRoot\env.ps1"
$container = if ($env:QUVI_PG_CONTAINER) { $env:QUVI_PG_CONTAINER } else { "quvi-postgres" }
$db   = ($env:SPRING_DATASOURCE_URL -split "/")[-1] -replace "\?.*$", ""
$user = $env:SPRING_DATASOURCE_USERNAME
if (-not $Out) { $Out = Join-Path $LocalDir ("quvi-" + (Get-Date -Format "yyyyMMdd-HHmm") + ".dump") }

Write-Host "[dump] $container : db=$db user=$user → $Out"
docker exec -e PGPASSWORD=$env:SPRING_DATASOURCE_PASSWORD $container pg_dump -U $user -d $db -Fc -f /tmp/quvi.dump
if ($LASTEXITCODE -ne 0) { throw "pg_dump failed" }
docker cp "${container}:/tmp/quvi.dump" $Out
docker exec $container rm -f /tmp/quvi.dump
Write-Host "[dump] 끝: $((Get-Item $Out).Length) bytes"
Write-Host "[dump] 함께 복사할 것: local\.env.local 의 QUVI_AT_REST_KEY 값, 폴더 local\data\keys\"
