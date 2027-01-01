package com.daquv.quvi.service.audit;

import com.daquv.quvi.config.security.ApiKeyAuthenticationToken;
import com.daquv.quvi.config.filter.MdcFilter;
import com.daquv.quvi.service.mcp.server.McpServer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Audit Log 한 줄이 어디서 들어왔는가 — 접속 IP · 채널 · 요청 상관 ID · 단말.
 *
 * <p>계약: 요청 스레드 밖(스케줄러·agent tool 루프)에서 부르면 {@link #bind} 로 심은 출처가 없는 한 {@link #NONE} 이다. 값이 없다는 것이 정상이다.
 * {@link #withoutRequest()} 안에서도 {@link #NONE} 이다 — 풀이 요청 문맥을 옮겨 와 있어도 그렇다.
 *
 * <p>why: 앞단(web_quvi)이 quvi-data 를 부르면 소켓 너머에 보이는 것은 web_quvi 서버다. 원 요청자의 값은
 * 위임 헤더로 오며, 그 헤더는 <b>API key 로 선 인증에서만</b> 믿는다 — 신원({@code X-Quvi-User-Id})과 같은 신뢰 모델이다.
 * 그 밖의 호출자가 같은 헤더를 보내도 소켓 값으로 돌아간다.
 *
 * <p>{@code tokenId}·{@code actingClient} 는 요청이 실은 access token 의 jti 와 {@code act.sub} 다 — 인증이 검증한 token 에서만
 * 오고({@link #markToken}), token 없이 온 요청은 null 이다.
 */
public record AuditOrigin(String clientIp, String channel, String requestId, String userAgent, String tokenId,
                          String actingClient) {

    public AuditOrigin(String clientIp, String channel, String requestId, String userAgent) {
        this(clientIp, channel, requestId, userAgent, null, null);
    }

    /** web_quvi 가 원 요청자의 접속 IP 를 실어 보내는 헤더. web_quvi 쪽 이름과 같아야 한다. */
    public static final String HEADER_CLIENT_IP = "X-Quvi-Client-Ip";

    /** 원 요청자의 단말(브라우저 User-Agent). */
    public static final String HEADER_USER_AGENT = "X-Quvi-Client-User-Agent";

    /** 앞단이 세운 요청 상관 ID — nginx 의 {@code X-Request-Id} 를 이어받거나 앞단이 만든 것. */
    public static final String HEADER_REQUEST_ID = "X-Quvi-Request-Id";

    /** 앞단이 요청 ID 를 안 실었을 때 쓰는, 프록시가 흔히 세우는 헤더. */
    private static final String HEADER_PROXY_REQUEST_ID = "X-Request-Id";

    public static final String CHANNEL_WEB = "web";
    public static final String CHANNEL_API = "api";
    public static final String CHANNEL_MCP = "mcp";
    public static final String CHANNEL_CONSOLE = "console";
    /** quvi-data 가 직접 받은 session 인증 호출. */
    public static final String CHANNEL_DIRECT = "direct";

    public static final List<String> CHANNELS =
            List.of(CHANNEL_WEB, CHANNEL_API, CHANNEL_MCP, CHANNEL_CONSOLE, CHANNEL_DIRECT);

    public static final AuditOrigin NONE = new AuditOrigin(null, null, null, null);

    /**
     * 인증 필터가 열어 둔 경로({@code /api/auth/**})에서 처리기가 API key 를 직접 확인했다는 표시 — 그 요청의 위임 헤더도
     * {@link ApiKeyAuthenticationToken} 으로 선 요청과 같이 믿는다. 앞단이 끝낸 로그인 줄이 앞단 자신의 주소를 달지 않게 한다.
     */
    public static final String KEY_VERIFIED_ATTRIBUTE = AuditOrigin.class.getName() + ".keyVerified";

    // 검증한 token 의 jti·act.sub 를 이 요청에 싣는 자리 — 요청 속성이라 스레드 문맥 스냅샷이 옮긴 요청에서도 읽힌다.
    private static final String TOKEN_ID_ATTRIBUTE = AuditOrigin.class.getName() + ".tokenId";
    private static final String ACTING_CLIENT_ATTRIBUTE = AuditOrigin.class.getName() + ".actingClient";

    // IPv4·IPv6(+IPv4 매핑) 문자 집합만 — 로그 주입과 엉뚱한 값을 같이 막는다.
    private static final Pattern IP_SHAPE = Pattern.compile("[0-9A-Fa-f:.]{2,45}");
    private static final Pattern REQUEST_ID_SHAPE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    // 요청 문맥으로는 가르지 못한다 — agent 풀은 turn 을 연 요청의 문맥을 그대로 옮겨 오고, 조건이 옮기는 일은 앞단의 요청
    // 스레드에서 돈다. 둘 다 그 요청이 한 일이 아니다.
    private static final ThreadLocal<Boolean> WITHOUT_REQUEST = new ThreadLocal<>();

    // WebSocket 메시지에는 요청 객체가 없다 — 접속을 연 handshake 의 출처를 메시지를 받는 동안 이 스레드에 심는다.
    private static final ThreadLocal<AuditOrigin> BOUND = new ThreadLocal<>();

    /** 심은 표시를 걷고 심기 전으로 되돌린다. 예외를 던지지 않는다. */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * 처리기가 API key 를 확인한 요청을 위임으로 표시하고, 로그 줄(MDC)·응답 헤더의 요청 ID 를 다시 고른다.
     *
     * <p>trap: 표시만 하고 다시 고르지 않으면 Audit Log 줄은 앞단의 ID 를, 로그와 응답은 MDC 필터가 먼저 정한 ID 를 들어
     * 한 요청이 ID 둘이 된다.
     */
    public static void markKeyVerified(HttpServletRequest request, HttpServletResponse response) {
        request.setAttribute(KEY_VERIFIED_ATTRIBUTE, Boolean.TRUE);
        MdcFilter.adoptTrusted(request, response, null);
    }

    /**
     * 인증이 검증한 access token 의 jti 와 {@code act.sub} 를 이 요청에 싣는다 — 이 요청을 서빙하며 남는 줄이 그 둘을 단다.
     *
     * <p>계약: 서명·발급자·audience 를 검증한 token 의 값만 넘긴다. 둘 다 null 이어도 된다.
     */
    public static void markToken(HttpServletRequest request, String tokenId, String actingClient) {
        if (tokenId != null) {
            request.setAttribute(TOKEN_ID_ATTRIBUTE, tokenId);
        }
        if (actingClient != null) {
            request.setAttribute(ACTING_CLIENT_ATTRIBUTE, actingClient);
        }
    }

    /**
     * 닫을 때까지 이 스레드가 남기는 줄은 요청이 없는 줄이다 — agent 의 도구 호출, Assignment Condition 이 한 이동.
     * 반환 핸들은 {@code finally}(try-with-resources)에서 닫는다.
     */
    public static Scope withoutRequest() {
        return bindWithoutRequest(true);
    }

    public static boolean isWithoutRequest() {
        return Boolean.TRUE.equals(WITHOUT_REQUEST.get());
    }

    /** 다른 스레드에서 찍어 둔 {@link #isWithoutRequest()} 를 이 스레드에 심는다 — 스레드를 건너도 표시가 따라가게. */
    public static Scope bindWithoutRequest(boolean withoutRequest) {
        Boolean previous = WITHOUT_REQUEST.get();
        if (withoutRequest) {
            WITHOUT_REQUEST.set(Boolean.TRUE);
        } else {
            WITHOUT_REQUEST.remove();
        }
        return () -> {
            if (previous == null) {
                WITHOUT_REQUEST.remove();
            } else {
                WITHOUT_REQUEST.set(previous);
            }
        };
    }

    /**
     * 닫을 때까지 이 스레드의 {@link #current()} 는 {@code origin} 이다. {@code null} 이면 아무것도 심지 않는다.
     * 반환 핸들은 {@code finally}(try-with-resources)에서 닫는다.
     *
     * <p>계약: 요청 스레드가 아닌 곳(WebSocket 메시지)에서만 쓴다. 스레드 문맥 스냅샷은 이것을 옮기지 않는다 —
     * 메시지를 받는 스레드 안에서 서는 turn 행·로그 줄만 이 출처를 단다.
     */
    public static Scope bind(AuditOrigin origin) {
        if (origin == null) {
            return () -> { };
        }
        AuditOrigin previous = BOUND.get();
        BOUND.set(origin);
        return () -> {
            if (previous == null) {
                BOUND.remove();
            } else {
                BOUND.set(previous);
            }
        };
    }

    /**
     * 접속을 여는 handshake 요청의 출처. {@code keyVerified} 는 handshake 가 API key 를 직접 확인했다는 뜻이다 — 그때만 앞단이 실은
     * 위임 헤더를 믿는다.
     */
    public static AuditOrigin ofHandshake(HttpServletRequest request, boolean keyVerified) {
        if (keyVerified) {
            request.setAttribute(KEY_VERIFIED_ATTRIBUTE, Boolean.TRUE);
        }
        return of(request, null);
    }

    public static AuditOrigin current() {
        // 요청 객체를 읽기 전에 — 요청이 끝난 뒤에도 도는 turn 이 읽으면 컨테이너가 이미 되돌린 객체일 수 있다.
        if (isWithoutRequest()) {
            return NONE;
        }
        AuditOrigin bound = BOUND.get();
        if (bound != null) {
            return bound;
        }
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servlet)) {
            return NONE;
        }
        return of(servlet.getRequest(), SecurityContextHolder.getContext().getAuthentication());
    }

    static AuditOrigin of(HttpServletRequest request, Authentication authentication) {
        boolean delegated = delegated(request, authentication);
        String forwardedIp = delegated ? ipOrNull(request.getHeader(HEADER_CLIENT_IP)) : null;
        String clientIp = forwardedIp != null ? forwardedIp : ipOrNull(request.getRemoteAddr());

        // 규칙이 고른 값이 없으면 이 요청이 로그 줄에 찍는 값(MdcFilter 가 만든 것)이다 — 줄과 로그가 같은 ID 를 든다.
        String requestId = requestIdOf(request, authentication);
        if (requestId == null) {
            requestId = MdcFilter.currentRequestId();
        }
        if (requestId == null) {
            requestId = UUID.randomUUID().toString();
        }

        String userAgent = request.getHeader(delegated && forwardedIp != null
                ? HEADER_USER_AGENT : "User-Agent");
        return new AuditOrigin(clientIp, channelOf(request, authentication, forwardedIp != null), requestId,
                cleaned(userAgent), attribute(request, TOKEN_ID_ATTRIBUTE), attribute(request, ACTING_CLIENT_ATTRIBUTE));
    }

    private static String attribute(HttpServletRequest request, String name) {
        return request.getAttribute(name) instanceof String value ? cleaned(value) : null;
    }

    /**
     * 이 요청이 받아 쓸 요청 ID — 앞단이 실어 보낸 값({@code X-Quvi-Request-Id}, API key 로 선 호출만), 그다음 프록시의
     * {@code X-Request-Id}. 모양이 틀린 값은 버린다. 둘 다 없으면 null 이고 호출자가 새로 만든다.
     *
     * <p>계약: 인증 전에 부르면({@code authentication} null) 앞단의 값은 보지 않는다 — 그 값은 신원과 같은 신뢰로만 받는다.
     * 예외는 처리기가 key 를 확인해 {@link #markKeyVerified} 로 표시한 요청이다.
     */
    public static String requestIdOf(HttpServletRequest request, Authentication authentication) {
        String forwardedId = delegated(request, authentication)
                ? idOrNull(request.getHeader(HEADER_REQUEST_ID)) : null;
        return forwardedId != null ? forwardedId : idOrNull(request.getHeader(HEADER_PROXY_REQUEST_ID));
    }

    // 경로로 먼저 가른다 — MCP 는 어느 인증으로 들어오든 그 표면이다.
    private static String channelOf(HttpServletRequest request, Authentication authentication, boolean viaWebQuvi) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        // 별칭 /mcp 도 같은 MCP 표면이다(BOT 의 옛 경로) — 접두로만 보면 그 경로의 tool 줄이 direct 로 떨어진다.
        if (path.startsWith("/mcp/") || path.equals(McpServer.ENDPOINT_LEGACY)) {
            return CHANNEL_MCP;
        }
        if (delegated(request, authentication)) {
            return viaWebQuvi ? CHANNEL_WEB : CHANNEL_API;
        }
        return CHANNEL_DIRECT;
    }

    /** 앞단이 원 요청자의 접속 IP 를 실어 보냈는가. 계약: 호출자가 {@link #delegated} 를 확인한 뒤에 부른다 — 그 전의 헤더는 믿지 않는다. */
    public static boolean forwardsClientIp(HttpServletRequest request) {
        return ipOrNull(request.getHeader(HEADER_CLIENT_IP)) != null;
    }

    /** API key 로 선 호출인가 — 앞단이 실어 보낸 위임 헤더를 믿어도 되는가. 신원 헤더({@code X-Quvi-User-Id})와 같은 신뢰다. */
    public static boolean delegated(HttpServletRequest request, Authentication authentication) {
        return authentication instanceof ApiKeyAuthenticationToken
                || Boolean.TRUE.equals(request.getAttribute(KEY_VERIFIED_ATTRIBUTE));
    }

    private static String ipOrNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return IP_SHAPE.matcher(trimmed).matches() ? trimmed : null;
    }

    private static String idOrNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return REQUEST_ID_SHAPE.matcher(trimmed).matches() ? trimmed : null;
    }

    // 제어 문자를 걷는다 — 줄바꿈이 낀 값이 로그·화면에서 줄을 위조하지 못하게.
    private static String cleaned(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replaceAll("\\p{Cntrl}", " ").trim();
        return cleaned.isEmpty() ? null : cleaned;
    }
}
