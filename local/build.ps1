# 세 모듈(quvi-data · quvi-agent · quvi-web)을 테스트 없이 빌드한다.  사용: .\build.ps1 [data|agent|web]
param([ValidateSet("all", "data", "agent", "web")] [string]$Module = "all")
. "$PSScriptRoot\env.ps1"
Set-Location $QuviDir
$pl = switch ($Module) { "data" { "-pl quvi-data" } "agent" { "-pl quvi-agent" } "web" { "-pl quvi-web" } default { "" } }

# 화면 번들은 npm 으로 따로 만들고 Maven 에는 frontend.skip 을 준다 — pom 의 exec(npm test)가 Maven 의 test 단계에 vitest 를 돌리는데,
# 그 시험 몇 개가 Node 24/Windows 에서 깨져 jar 가 안 나온다(Dockerfile 도 dist 만 받아 같은 방식으로 만든다).
if ($Module -in @("all", "web")) {
    Push-Location (Join-Path $QuviDir "quvi-web\frontend")
    if (-not (Test-Path node_modules)) { & npm ci; if ($LASTEXITCODE -ne 0) { Pop-Location; throw "npm ci failed" } }
    & npm run build
    if ($LASTEXITCODE -ne 0) { Pop-Location; throw "frontend build failed" }
    Pop-Location
}
$args = @("-B", "package", "-Dmaven.test.skip=true", "-Dfrontend.skip=true", "-Dfile.encoding=UTF-8") + ($(if ($pl) { $pl.Split(" ") } else { @() }))
& mvn @args
if ($LASTEXITCODE -ne 0) { throw "mvn failed ($LASTEXITCODE)" }
