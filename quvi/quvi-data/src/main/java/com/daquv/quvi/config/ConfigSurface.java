package com.daquv.quvi.config;

import java.util.ArrayList;
import java.util.List;

/**
 * 이 배포가 채울 수 있는 설정 키의 정본 목록(L1/L2).
 *
 * <p>계약: 여기 담긴 키는 {@code application.yml} 에 {@code ${ENV:기본값}} 형태로 선언돼
 * 있어야 하고 {@code defaultValue} 가 그 기본값과 문자열로 일치해야 한다 — 목록과 yml 이
 * 갈리는 것은 {@code ConfigBindingPolicyTest} 가 막는다.
 *
 * <p>함정: 비밀값은 반드시 {@link Key#secretGate} 로 선언한다. {@link ConfigSurfaceLogger} 는
 * 해석된 값을 기동 로그에 그대로 찍지만, 비밀 키만은 "설정됨/미설정"만 찍는다. {@code of}·{@code gate}
 * 로 선언하면 값이 로그에 남는다.
 */
public final class ConfigSurface {

    private ConfigSurface() {
    }

    /**
     * @param blankMeaning 값이 비었을 때 실제로 무엇이 꺼지는가. null 이면 "빈 값"에 특별한
     *                     의미가 없다는 뜻이다. 값 유무로 기능을 가르는 키에서만 채운다 —
     *                     그런 키는 이름이 어긋나도 "일부러 껐다"와 구분되지 않아서, 기동
     *                     로그가 유일한 판별 수단이 된다.
     * @param secret       true 면 기동 로그에 값 대신 설정 여부만 남는다.
     */
    public record Key(String name, String defaultValue, String blankMeaning, boolean secret) {

        static Key of(String name, String defaultValue) {
            return new Key(name, defaultValue, null, false);
        }

        static Key gate(String name, String blankMeaning) {
            return new Key(name, "", blankMeaning, false);
        }

        static Key secretGate(String name, String blankMeaning) {
            return new Key(name, "", blankMeaning, true);
        }
    }

    /** 배포 환경의 사실에 의존하는 키 — 기본값은 우연히 맞을 때만 맞는다. */
    public static final List<Key> L1 = List.of(
            Key.gate("quvi.instance-id", "HOSTNAME → 부팅마다 새 UUID 로 폴백 (재시작 후 자기 행 식별 불가 — 기동 즉시 정리 꺼짐)"),
            Key.secretGate("quvi.instance-key", "GET /internal/instance 가 404 — 배포가 남은 일을 묻지 못한다"),
            Key.gate("system.expire.date", "시스템 만료 검사 비활성 — 로그인이 만료로 막히지 않는다"),
            Key.gate("quvi.default-universe-id", "배정 없는 사용자·위임 행위자가 좌표 없이 남아 질의가 거부된다"),
            Key.secretGate("quvi.bootstrap-api-key.value",
                    "기동 때 API key 를 등록하지 않는다 — DBA 가 넣지 않은 배포는 key 가 없어 위임 호출이 모두 거절된다"),
            // 기본값으로도 기동하지만 OAuth redirect·결과·알림 링크가 외부 client 에게 localhost 로 나간다.
            Key.of("quvi.public-base-url", "http://localhost:8199"),
            // 비밀은 아니지만 수 KB 라 값 대신 설정 여부만 찍는다 — 받은 License 의 칸은 DeploymentLicense 가 한 줄로 남긴다.
            Key.secretGate("quvi.license.value", "CI 가 만든 빌드는 모든 API·MCP 호출을 거절한다 — 개발 빌드만 서비스한다"));

    /** 기본값이 대체로 정답이지만 환경 특성에 따라 조정하는 키. */
    public static final List<Key> L2 = List.of(
            Key.of("app.mcp.response-timeout-ms", "30000"),
            Key.of("app.egress.insecure-tls", "false"),
            Key.of("app.egress.failover.probe-interval-ms", "10000"),
            Key.of("app.egress.failover.probe-timeout-ms", "2000"),
            Key.of("app.egress.failover.probe-path", "/health"),
            Key.of("app.egress.failover.probe-mode", "http"),
            Key.of("quvi.workflow-data.expire-time-hours", "168"),
            Key.of("quvi.workflow-data.zombie-expire-time-hours", "720"),
            Key.of("quvi.workflow-data.cleanup-interval-ms", "600000"),
            Key.of("quvi.audit-log.retention-days", "0"),
            Key.of("quvi.conversation-retention.days", "0"),
            Key.of("quvi.mcp-server.enabled", "false"),
            Key.of("quvi.mcp-server.stream-enabled", "false"),
            Key.of("quvi.mcp-server.component-addresses-enabled", "false"),
            Key.of("quvi.mcp-server.stream-idle-ms", "600000"),
            Key.of("quvi.mcp-server.large-result-rows", "250000"),
            Key.of("quvi.auth.password-login-enabled", "true"),
            Key.of("quvi.auth.login-pause.max-failures", "5"),
            Key.of("quvi.auth.login-pause.window-minutes", "15"),
            Key.of("quvi.auth.login-pause.pause-minutes", "5"),
            Key.gate("quvi.auth.second-factor.required-roles", "2차 인증을 필수로 거는 역할이 없다 — 스스로 켠 사람만 코드를 묻는다"),
            Key.gate("quvi.auth.second-factor.reset-user-ids", "기동 때 2차 인증을 풀어 줄 사람이 없다"),
            Key.of("quvi.auth.second-factor.issuer", "quvi"),
            Key.of("quvi.auth.second-factor.ticket-minutes", "5"),
            Key.of("quvi.mcp.approval-required", "false"),
            Key.of("quvi.mcp-event.approval-required", "true"),
            Key.of("quvi.webhook.read-timeout-ms", "10000"),
            Key.of("quvi.mcp-event.enabled", "false"),
            Key.of("quvi.mcp-event.client-webhook-enabled", "false"),
            Key.gate("quvi.oauth.cimd.trusted-hosts", "CIMD 를 받지 않는다 — client 등록은 DCR 뿐"),
            Key.gate("quvi.oauth.trusted-issuer.url", "외부 발급자의 access token 을 MCP 표면에서 받지 않는다"),
            Key.gate("quvi.oauth.trusted-issuer.jwks-url",
                    "JWKS 주소를 <url>/.well-known/openid-configuration 의 jwks_uri 에서 읽는다"),
            Key.of("quvi.oauth.trusted-issuer.user-claim", "email"),
            Key.of("quvi.oauth.trusted-issuer.algorithms", "RS256"),
            Key.of("quvi.security.api-key.accept-ed25519", "true"),
            // 넷째 값 client-secret-hash 는 비밀에서 나온 값이라 여기 없다 — 해석값이 기동 로그에 찍힌다. 그것만 빠지면
            // McpOAuthFrontResource 가 경고하고 끈다.
            Key.gate("quvi.oauth.front-resource.url", "앞단 proxy 를 두 번째 resource 로 받지 않는다 — 그 audience 의 token 은 통하지 않는다"),
            Key.gate("quvi.oauth.front-resource.name", "앞단 proxy 를 켜지 않는다 — 네 값이 다 있어야 켜진다"),
            Key.gate("quvi.oauth.front-resource.client-id", "앞단 proxy 를 켜지 않는다 — 네 값이 다 있어야 켜진다"),
            Key.of("app.db-pool.query-timeout-seconds", "600"),
            Key.of("app.db-pool.leak-detection-threshold-ms", "660000"),
            Key.of("app.db-pool.test-connection-timeout-ms", "5000"),
            Key.of("app.db-pool.trust-server-certificate", "false"),
            Key.of("app.eval.run-settings-snapshot.enabled", "true"),
            Key.of("quvi.seed.prompt-language", "ko"),
            Key.of("quvi.ui-language", "${QUVI_DEFAULT_UI_LANGUAGE:ko}"),
            Key.of("quvi.signup-code.default-validity-days", "14"),
            Key.of("quvi.issue.open-question-cap", "10"),
            Key.of("quvi.sql-agent.loop-time-ceiling-ms", "1200000"),
            Key.of("quvi.pipeline.concurrent-runs", "2"),
            Key.of("quvi.pipeline.run-fetch-parallelism", "4"),
            Key.of("quvi.pipeline.stream-max-rows", "5000000"),
            Key.of("quvi.pipeline.stream-max-values", "1000"),
            Key.of("quvi.pipeline.generations", "1"),
            Key.of("quvi.pipeline.quarantine-keep-per-stream", "1000"),
            Key.of("quvi.pipeline.raw-keep-runs", "7"),
            Key.of("quvi.pipeline.run-history", "200"),
            Key.of("quvi.pipeline.http-timeout-ms", "60000"),
            Key.of("quvi.pipeline.db-source-max-rows", "5000000"),
            Key.of("quvi.pipeline.running-stale-after-ms", "21600000"),
            Key.of("quvi.pipeline.file-max-bytes", "104857600"),
            Key.of("quvi.pipeline.decoded-max-bytes", "268435456"),
            Key.gate("quvi.notification.allowed-recipients",
                    "옛 받는 곳 default 를 만들지 않는다 — 받는 곳은 알림 설정 화면에서만 정한다"),
            Key.of("quvi.approval.pending-days", "14"),
            // 주소·비밀은 secretGate — 주소에 key 가 실릴 수 있어 해석값이 기동 로그에 찍히면 안 된다.
            Key.secretGate("quvi.approval.external.url",
                    "바깥 승인 방식이 없다 — Approval Rule 이 EXTERNAL 을 고르지 못하고 보내기·되부름 받기·묻기가 모두 꺼진다"),
            Key.secretGate("quvi.approval.external.secret",
                    "url 이 있어도 보내지도 되부름을 받지도 못한다 — 서명할 비밀이 없다"),
            Key.secretGate("quvi.approval.external.status-url",
                    "되부름만 받는다 — 바깥 시스템에 결정을 묻지 않는다"),
            Key.gate("quvi.approval.external.callback-base-url",
                    "보내는 본문에 되부름 주소를 싣지 않는다 — 바깥 시스템이 되부를 곳을 따로 알아야 한다"),
            Key.of("quvi.approval.external.timeout-ms", "10000"),
            Key.of("quvi.approval.external.poll-interval-ms", "60000"),
            Key.of("quvi.approval.external.pending-poll-lease-seconds", "300"),
            Key.of("quvi.notification.max-rows", "50"),
            Key.of("quvi.notification.cooldown-minutes", "1440"),
            Key.of("quvi.notification.daily-limit", "0"),
            Key.of("quvi.notification.mail.enabled", "false"),
            Key.of("quvi.notification.mail.accent-color", "#1785ff"),
            Key.of("quvi.notification.mail.brand-name", "QUVI"),
            Key.of("quvi.log-sources.ring-capacity", "5000"),
            Key.of("quvi.log-sources.ring-max-chars", "2000000"),
            Key.of("app.slow-log.enabled", "true"),
            Key.of("app.slow-log.request-threshold-ms", "3000"),
            Key.of("app.slow-log.query-threshold-ms", "1000"),
            Key.of("app.slow-log.acquire-threshold-ms", "100"),
            Key.of("app.slow-log.introspection-threshold-ms", "1000"),
            Key.gate("app.federation.duckdb.temp-directory",
                    "federation 디스크 spill 꺼짐 — memory-limit 을 넘는 join 은 디스크로 내리지 않고 실패한다"),
            new Key("app.federation.duckdb.memory-limit", "1500MB",
                    "federation 메모리 상한 없음 — DuckDB 기본값(시스템 메모리의 80%)을 쓴다", false),
            Key.of("quvi.document.sql.memory-limit", "256MB"),
            Key.gate("quvi.attachment-staging.dir",
                    "quvibot.workspace.dir 도 비면 session 파일 작업 공간의 거처를 정할 기준이 없다"),
            Key.gate("quvi.quvibot.workspace.dir",
                    "attachment-staging.dir 의 형제 quvibot-workspace 를 쓴다 — 그것도 비면 session 파일 작업 공간이 꺼진다"),
            Key.gate("app.eval.compare.spill-dir",
                    "채점 디스크 spill 꺼짐 — gold·pred 결과를 전부 힙에 둔다 (결과가 크면 그만큼 힙을 쓴다)"));

    public static List<Key> all() {
        List<Key> all = new ArrayList<>(L1);
        all.addAll(L2);
        return List.copyOf(all);
    }
}
