# 공통 환경 — 각 run-*.ps1 이 dot-source 한다.  사용: . "$PSScriptRoot\env.ps1"
# 비밀값은 .env.local(KEY=VALUE, git 제외)에서 읽는다. 나머지는 여기 적힌 로컬 기본값이다.

$ErrorActionPreference = "Stop"
$LocalDir = $PSScriptRoot
$RepoDir  = Split-Path $LocalDir -Parent
$QuviDir  = Join-Path $RepoDir "quvi"
$DataDir  = Join-Path $LocalDir "data"

# ── .env.local (비밀값 + 이 PC 만의 값) ──
$envFile = Join-Path $LocalDir ".env.local"
if (-not (Test-Path $envFile)) { throw ".env.local 이 없다: $envFile  (SERVER_SETUP.md 5장)" }
Get-Content $envFile | ForEach-Object {
    $line = $_.Trim()
    if ($line -and -not $line.StartsWith("#") -and $line.Contains("=")) {
        $i = $line.IndexOf("=")
        [Environment]::SetEnvironmentVariable($line.Substring(0, $i).Trim(), $line.Substring($i + 1).Trim(), "Process")
    }
}

# ── 도구 경로 ── (.env.local 의 JAVA_HOME·MAVEN_HOME 이 있으면 그것을, 없으면 시스템 값·기본 위치)
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = [Environment]::GetEnvironmentVariable("JAVA_HOME", "Machine") }
$mavenBin = if ($env:MAVEN_HOME) { "$env:MAVEN_HOME\bin" } else { "C:\tools\apache-maven-3.9.16\bin" }
$env:Path = "$env:JAVA_HOME\bin;$mavenBin;C:\Program Files\Git\cmd;$env:Path"

# ── 이 PC 만의 값 (.env.local 로 바꾼다) ──
#   QUVI_DB_URL    = quvi 자체(계정·대화·설정)가 쓰는 PostgreSQL. 기본은 로컬 Docker quvi-postgres(15432)의 quvi DB
#   QUVI_PUBLIC_URL= 브라우저가 여는 주소. 밖에서 들어오게 열면(Tailscale Funnel 등) https 주소로 바꾼다 — 토큰 발급자(iss)라 틀리면 로그인이 안 된다
$dbUrl     = if ($env:QUVI_DB_URL)    { $env:QUVI_DB_URL }    else { "jdbc:postgresql://localhost:15432/quvi" }
$publicUrl = if ($env:QUVI_PUBLIC_URL) { $env:QUVI_PUBLIC_URL.TrimEnd("/") } else { "http://localhost:8030" }
$isHttps   = $publicUrl.StartsWith("https://")

# ── 공통: DB ──
$env:SPRING_DATASOURCE_URL      = $dbUrl
$env:SPRING_DATASOURCE_DRIVER   = "org.postgresql.Driver"
$env:HIBERNATE_DIALECT          = "org.hibernate.dialect.PostgreSQLDialect"
$env:HIKARI_SCHEMA              = "public"
$env:SPRING_DATASOURCE_USERNAME = $env:DB_USERNAME
$env:SPRING_DATASOURCE_PASSWORD = $env:DB_PASSWORD

# ── 공통: 포트·주소 ──
$env:QUVI_PORT        = "8199"   # quvi-data
$env:QUVI_AGENT_PORT  = "8020"   # quring-agent
$env:QUVI_WEB_PORT    = "8030"   # quring-web (브라우저가 여는 주소)
$env:TZ               = "Asia/Seoul"
$env:QUVI_LICENSE     = ""       # 로컬 빌드(커밋 스탬프 없음)는 개발 빌드라 License 없이 돈다. 값을 넣지 말 것.
$env:EGRESS_INSECURE_TLS = "false"

# ── quvi-data ──
$env:QUVI_PUBLIC_BASE_URL          = "http://localhost:8199"
$env:QUVI_MCP_SERVER_ENABLED       = "true"
$env:QUVI_UI_LANGUAGE              = "ko"
$env:CORS_ALLOWED_ORIGINS          = if ($publicUrl -eq "http://localhost:8030") { $publicUrl } else { "$publicUrl,http://localhost:8030" }
$env:QUVI_ATTACHMENT_STAGING_DIR   = Join-Path $DataDir "attachment-staging"
$env:QUVI_QUVIBOT_WORKSPACE_DIR    = Join-Path $DataDir "data-workspace"
$env:FEDERATION_DUCKDB_TEMP_DIR    = Join-Path $DataDir "federation-spill"
$env:QUVI_EVAL_SPILL_DIR           = Join-Path $DataDir "eval-spill"
$env:QUVI_DB_SOURCE_KEY_DIR        = Join-Path $DataDir "keys"
# quring-agent 가 사람마다 찍어 주는 JWT 를 quvi-data 의 /mcp/data 가 믿게 한다 (발급자 = QUVI_AGENT_ISSUER_URL, 키는 agent 의 /oauth/jwks)
$env:QUVI_OAUTH_TRUSTED_ISSUER_URL        = $publicUrl
$env:QUVI_OAUTH_TRUSTED_ISSUER_JWKS_URL   = "http://localhost:8020/oauth/jwks"
$env:QUVI_OAUTH_TRUSTED_ISSUER_USER_CLAIM = "sub"
$env:QUVI_OAUTH_TRUSTED_ISSUER_ALGORITHMS = "RS256"
# quvi-data 는 기본이 /v3 아래에 서지만 MCP 주소는 <QUVI_PUBLIC_BASE_URL>/mcp/data 로 알린다 — 앞단 프록시 없이 쓰려고 루트에 세운다
$env:SERVER_SERVLET_CONTEXT_PATH          = "/"

# ── quring-agent ──
$env:QUVI_AGENT_ISSUER_URL          = $publicUrl
$env:QUVI_AGENT_LOGIN_SECURE_COOKIE = if ($isHttps) { "true" } else { "false" }   # https 로 열면 쿠키도 secure
$env:QUVI_AGENT_DEFAULT_LANGUAGE    = "ko"
$env:QUVI_AGENT_WORKSPACE_DIR       = Join-Path $DataDir "agent-workspace"
$env:QUVI_AGENT_SANDBOX_TIER        = "none"      # container 로 바꾸면 대화마다 docker 컨테이너를 만든다
# 1인 배포 패치(이 포크가 더한 것) — 쓸 수 있는 계정이면 모든 quring.* 권한을 가진 것으로 보고, 같은 PC(127.0.0.1)의 MCP 서버 등록을 받는다
$env:QUVI_AGENT_SINGLE_USER         = "true"
$env:QUVI_AGENT_MCP_ALLOW_LOOPBACK  = "true"
$env:QUVI_AGENT_CREDENTIALS_POOL_ROOT = Join-Path $DataDir "credentials"

# ── quring-web ──
$env:QUVI_WEB_AGENT_URL        = "http://localhost:8020"
$env:QUVI_WEB_DEFAULT_LANGUAGE = "ko"
$env:QUVI_WEB_DATA_URL         = "http://localhost:8199"

function Find-Jar([string]$moduleDir, [string]$prefix) {
    $jar = Get-ChildItem (Join-Path $moduleDir "target") -Filter "$prefix*.jar" -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -notlike "*-sources.jar" -and $_.Name -notlike "*.original" } |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $jar) { throw "jar 가 없다: $moduleDir\target\$prefix*.jar — 먼저 build.ps1 을 돌린다" }
    return $jar.FullName
}
