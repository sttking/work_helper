package com.daquv.quvi.config.filter;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.audit.ConversationReadTargets;
import com.daquv.quvi.service.audit.ConversationReadTargets.Reading;
import com.daquv.quvi.service.mcp.server.McpServer;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UrlPathHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 쓰기 요청이 모이는 공통 입구 — 여기를 지나는 조작이 자동으로 Audit Log에 남는다.
 *
 * <p>invariant: <b>조작마다 심지 않는다.</b> 새 조작 표면이 생겨도 그 표면을 고치지 않아도 잡힌다.
 * 심는 방식이면 새 조작마다 빠뜨릴 자리가 생기고, 빠뜨린 것은 세어 볼 곳이 없다 — 기록에 없는 것이
 * "안 일어났다" 인지 "안 남겼다" 인지 구별되지 않는 순간 표 전체의 값이 사라진다.
 *
 * <p>invariant: 통과한 것과 막힌 것을 <b>같은 모양으로</b> 남긴다. 응답 상태가 그 판정이다 — 200 으로 답하고도 거절한
 * 핸들러는 {@link #REFUSED_ATTRIBUTE} 로 그 판정을 뒤집는다.
 *
 * <p>함정: 이 필터의 자리는 security chain 안, 인증 <b>뒤</b>·인가 <b>앞</b>이다({@code SecurityConfig}).
 * 인증 앞에 서면 행위자 자리가 늘 비고, 인가 뒤(chain 밖 servlet filter)에 서면 역할·미인증으로 막힌
 * 요청이 여기 닿지 않아 "막힌 것" 이 표에서 사라진다. {@code @Component} 라 servlet filter 로도
 * 등록되지만 {@link OncePerRequestFilter} 라 chain 안에서 이미 돈 요청은 건너뛴다.
 *
 * <p>대화가 든 조회는 여기 안 남는다 — GET 이 아니라서가 아니라, 질문·생성 SQL·결과가 대화의 내용물이라
 * 대화와 같은 자리에 같은 수명으로 살기 때문이다. POST 로 도는 조회 경로는 아래 목록이 뺀다.
 * 운영자가 Semantic Layer 정의를 읽는 GET 은 그 반대다 — 아무 대화도 그 열람을 들고 있지 않아 여기
 * 안 남으면 어디에도 없다. 그래서 그 경로의 GET 은 남긴다({@link #DEFINITION_READ_PREFIXES}).
 *
 * <p>대화를 여는 GET 은 둘로 갈린다. <b>소유자 본인</b>의 열람은 남기지 않는다(위와 같은 이유). <b>소유자가 아닌 사람</b>의
 * 열람은 남긴다 — 열람자의 기록은 대화가 들고 있지 않다. 막힌 시도도 같은 줄이다({@link ConversationReadTargets}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditLogFilter extends OncePerRequestFilter {

    /**
     * POST 지만 조작이 아닌 경로 — 질문하고 결과를 받는 자리다. 대화가 이미 들고 있으므로 여기
     * 두 벌로 두지 않는다.
     */
    static final String[] QUERY_PATHS = {
            "/db-browse/preview",
            "/db-browse/query",
            "/db-browse/export",
            "/db-browse/export-query",
            "/document/queries/preview",
            // Guardrail 시험 — 아무것도 바꾸지 않고, 본문이 운영자가 붙여 넣은 원문(주민번호·카드번호 같은 실데이터)이다.
            // 요약에 실으면 Guardrail 이 어디에도 두지 않는 원문이 Audit Log 의 수명으로 남는다.
            "/mcp-gateway/guardrail/test",
            "/mcp/",
    };

    /** {@link #QUERY_PATHS} 와 같은 까닭이지만 그 경로 하나만 — 접두로 빼면 그 아래의 쓰기까지 빠진다. */
    static final String[] QUERY_EXACT_PATHS = {
    };

    /**
     * 화면이 주기적으로 묻는 상태인데 POST 인 경로 — 남기면 한 사람의 열람 한 번이 수십 줄이 된다. Bench 의 적재 진행은
     * 적재가 도는 내내 1초에 한 번 넘게 묻는다. 그 경로 하나만 뺀다 — 옆의 적재·중단은 쓰기다.
     */
    static final String[] POLLED_POST_PATHS = {
            "/query-guard/similarity/bench/load-set/progress",
    };

    /**
     * chat 의 발화 저장·잘라내기 — 본문이 곧 대화 내용이라 소유자 본인의 호출은 남기지 않는다. 다만 경로에
     * session id 가 없어(저장은 본문에, 잘라내기는 발화 id 뒤에 있다) 핸들러 앞에서 소유자를 가리지 못한다. 두 핸들러가 소유자의
     * 호출만(저장은 아직 서지 않은 session 도) 받으므로 받아들여진 호출만 빼고, 거절된 시도는 막힌 시도라 남긴다.
     *
     * <p>함정: {@link #QUERY_PATHS} 처럼 접두로 빼면 남의 대화에 말을 싣거나 대화를 잘라내려다 막힌 시도가 어디에도 남지 않는다.
     */
    static final List<Pattern> OWN_CONVERSATION_WRITES = List.of(
            Pattern.compile("/chat/messages"),
            Pattern.compile("/chat/messages/[^/]+/delete"));

    /**
     * 공통 입구가 아니라 <b>자기 자리에서</b> 남기는 경로 — 여기서도 남기면 한 조작이 두 줄이 된다.
     * 로그인은 행위자가 자칭한 신원이고 대상이 들어온 수단이라, 입구가 유도할 수 있는 모양이 아니다.
     */
    static final String[] SELF_RECORDING_PATHS = {
            "/api/auth/login",
            "/api/auth/login-record",
            "/api/auth/logout-record",
            // 로그인 세션을 세고 끝내는 자리 — 밀어낸 끝·끝난 로그인 세션의 logout 을 자기 자리에서 남긴다. 연 것 자체는 로그인의 일부다.
            "/api/auth/login-session",
            "/api/auth/login-session/end",
            // 2차 인증 단계 — 로그인의 연장이라 같은 이유로 자기 자리에서 남긴다.
            "/api/auth/second-factor/verify",
            "/api/auth/second-factor/enroll/begin",
            "/api/auth/second-factor/enroll/confirm",
            // MCP 표면의 옛 별칭 — tool 호출은 MCP 표면이 남긴다. 접두 "/mcp/" 는 끝 슬래시 없는 이 경로를 못 잡는다.
            McpServer.ENDPOINT_LEGACY,
    };

    /**
     * 조작이 아닌 기계의 밀어넣기 — 누가 무엇을 바꾼 것이 아니다. 남기면 web_quvi 가 몇 초마다 미는 로그가 표를 덮고,
     * 그 로그 줄(사용자 id·SQL 조각·오류 문장)이 가려지지 않은 채 요약으로 Audit Log 의 수명을 산다.
     *
     * <p>함정: {@link #shouldNotFilter} 로 통째로 빼면 안 된다. 인가가 API key 앞단만 들이므로 session 으로 부른 사람은
     * 핸들러 앞에서 막힌다 — 그 막힌 시도는 입구 말고 남길 곳이 없다. 핸들러에 닿은 요청만 건너뛴다. 막힌 요청은 본문을
     * 읽은 이가 없어 요약에 로그 줄이 실리지 않는다.
     */
    static final String[] NOT_OPERATION_PATHS = {
            "/internal/logs/ingest",
            // 화면이 쓰기 뒤에 스스로 보내는 Branch 포인터 밀기 — 사람이 고른 것이 아니고, 그 쓰기는 이미 제 줄로 남았다.
            // 남기면 편집하는 동안 몇 분마다 아무도 하지 않은 Branch 작업 한 줄이 쌓인다. 명시 전환(active-branch)은 남는다.
            "/semantic-layer/versions/active-branch/touch",
    };

    /**
     * 남기되 본문은 요약에 싣지 않는 경로 — 밖의 시스템이 부르며 실은 본문은 그 호출 하나에 쓸 업무 자료다.
     * 요약에 실으면 Audit Log 의 수명으로 남는다. 부름 자체(행위자·대상·받아들여졌는지)는 그대로 남는다.
     */
    static final List<Pattern> BODY_KEPT_OUT_PATHS = List.of(
            // 바깥 승인 시스템의 결정에 든 메모는 그 사람의 글이다 — 받은 결정은 승인 틀의 줄(approval.receive)로 남고, 여기 남는
            // 것은 그 틀에 닿지 못한 부름(너무 큰 본문)뿐이다.
            Pattern.compile("/approval-callback/[^/]+"),
            // 비밀 카드의 [적용] — 본문이 사람이 친 비밀이다. 칸 이름으로 가리는 것은 이름이 비밀답지 않은 칸을 놓친다.
            Pattern.compile(Pattern.quote(McpServer.ENDPOINT_SECRET_CARD_APPLY)));

    /**
     * 인증된 사람 없이 열린 경로에서 처리기가 직접 잰 신원 — 있으면 그것이 행위자다. 없으면 {@code anonymous}: 정말 아무도 모르는
     * 요청에만 남겨야 낯선 이의 막힌 쓰기와 갈린다. 값은 사람이 읽는 이름이고, 처리기가 신원을 확인한 뒤에만 단다.
     */
    public static final String ACTOR_ATTRIBUTE = AuditLogFilter.class.getName() + ".actor";

    /**
     * 핸들러가 요청의 줄 요약 뒤에 더할 한 줄 — 요청 본문이 말하지 않는 것(바꾸기 전 값)을 싣는다. 값은 문자열이고 비밀을 싣지
     * 않는다. 핸들러가 받아들여 끝낸 요청에만 서므로 막힌 요청의 줄에는 없다.
     */
    public static final String NOTE_ATTRIBUTE = AuditLogFilter.class.getName() + ".note";

    /**
     * 핸들러가 정한 요청의 Target — 경로에 id 가 없어 {@link AuditTargetNamer} 가 핸들러 앞에서 이름을 읽지 못하는 요청(만들기처럼
     * 가리킬 행이 요청이 끝난 뒤에야 생기는 것, 새로 만드는 받는 곳)이 세운다. 서 있으면 응답 상태와 상관없이 경로로 푼 대상 대신
     * 이것이 Target 이다. 값은 문자열이고 비밀을 싣지 않는다. 세울 때는 {@link #markTarget}.
     */
    public static final String TARGET_ATTRIBUTE = AuditLogFilter.class.getName() + ".target";

    /**
     * 핸들러가 200 으로 답하고도 거절한 요청의 Reason — 남의 대화가 있다는 것도 드러내지 않으려고 거절을 응답 상태로 알리지 않는
     * 자리(남의 turn 멈추기, 남의 대화에 Trigger turn 남기기)가 세운다. 서 있으면 응답 상태와 상관없이 막힌 줄로 남고, 4xx 로
     * 답한 요청이면 "HTTP 4xx" 대신 이 값이 Reason 이 된다(화면에 띄운 거절 문장을 그대로 남기려는 자리). 값은 문자열이고
     * 비밀을 싣지 않는다. 세울 때는 {@link #markRefused}.
     */
    public static final String REFUSED_ATTRIBUTE = AuditLogFilter.class.getName() + ".refused";

    /**
     * 핸들러에 닿으면 자기 자리에서 남기는 경로 — 닿은 요청은 여기서 남기지 않는다. 행위자가 부른 사람이 아니거나
     * (IdP·Assignment Condition) 줄의 모양이 요청이 아니라 그 안에서 도는 도구 호출이라 입구가 유도할 모양이 아니다.
     *
     * <p>함정: 통째로 빼면 안 된다. 인가가 API key 앞단만 들이므로, session 으로 부른 사람은 핸들러 앞에서 막혀 자기
     * 자리의 기록이 돌지 않는다 — 입구까지 빼면 그 막힌 시도가 어디에도 없다.
     */
    private static final String[] RECORDED_BY_HANDLER_PATHS = {
            // 조건 배정 — 바뀐 것이 있을 때만 Assignment Condition 의 이름으로 남긴다.
            "/universes/reassign-by-attributes",
    };

    /**
     * 처리기가 줄을 남길 자리에 요청을 넘겼다는 표식 — {@link #RECORDED_ONCE_HANDED_OVER_PATHS} 의 요청은 이것이 선 것만 입구가
     * 건너뛴다. 값은 {@link Boolean#TRUE}. 요청을 받는 중에 남긴 줄이면 {@code AuditLogService} 가 스스로 세운다.
     */
    public static final String HANDED_OVER_ATTRIBUTE = AuditLogFilter.class.getName() + ".handedOver";

    /**
     * {@link #RECORDED_BY_HANDLER_PATHS} 와 같은 까닭이지만, 줄은 핸들러가 아니라 그 뒤의 service 가 남긴다 — 핸들러에 닿고도
     * 넘기기 전에 거절된 요청(읽지 못한 본문, 호출이 없는 카드)은 어디에도 없게 된다. 그래서 넘긴 요청만 건너뛰고
     * ({@link #HANDED_OVER_ATTRIBUTE}), 나머지는 막힌 시도로 여기서 남긴다.
     */
    static final List<Pattern> RECORDED_ONCE_HANDED_OVER_PATHS = List.of(
            // 확인 카드의 [적용] — 그 호출은 도구 dispatcher 가 tool 줄로 남기고, 도구에 닿기 전의 거절은 ConfirmCardApplyService 가
            // 같은 tool 줄로 남긴다. 여기서도 남기면 누른 한 번이 두 줄이 된다.
            Pattern.compile("/quvi-bot/confirm-cards/apply"),
            // 확인 카드의 [취소] — 쓰기 ExecuteSql 카드의 거절은 그 service 가 Write 줄로 남기고 넘긴다. 다른 카드의 취소는 넘기지 않아 여기서 남긴다.
            Pattern.compile("/quvi-bot/confirm-cards/decline"),
            // MCP 가 링크로 연 비밀 카드의 [적용] — 콘솔 카드의 [적용]과 같은 길이라 줄도 그 길이 남긴다. 두 문 모두.
            Pattern.compile("/quvi-bot/secret-cards/apply"),
            Pattern.compile(Pattern.quote(McpServer.ENDPOINT_SECRET_CARD_APPLY)),
            // Masking Release 의 신청·취소·결정과 바깥 승인 시스템의 결정 — 승인 틀이 approval.* 줄을 남길 때 넘긴다(ApprovalAuditTrail).
            // 그 줄이 서기 전의 거절(긴 사유·메모, 읽지 못한 본문, 너무 큰 바깥 본문)은 넘기지 않아 여기서 남는다.
            Pattern.compile("/chat/release-request"),
            Pattern.compile("/chat/release-request/mine/[^/]+/cancel"),
            Pattern.compile("/chat/release-request/decidable/[^/]+/(?:approve|reject|revoke)"),
            Pattern.compile("/approval-callback/[^/]+"),
            // 채팅 확인 카드의 [승인]·[거절]과 보고서·초안 화면의 저장한 쓰기 부르기 — 쓰기의 줄(물음·결정·결과)이나 그 앞 관문의
            // tool 줄이 남을 때 넘긴다. 그 줄 앞의 거절(남의 대화의 카드, 문서가 품지 않은 Data Endpoint)은 여기서 남는다.
            Pattern.compile("/chat/write-cards/(?:apply|decline)"),
            Pattern.compile("/report/[^/]+/endpoint-writes/[^/]+"),
            Pattern.compile("/canvas/drafts/[^/]+/endpoint-writes/[^/]+"),
            // Pipeline 파일 올리기 — 받아들인 것도 거절한 것도 PipelineService 가 이름·크기·sha256 을 실은 제 줄로 남기고 넘긴다.
            // 그 앞의 거절(읽지 못한 파일, 없는 Pipeline)은 넘기지 않아 여기서 남는다.
            Pattern.compile("/pipelines/[^/]+/files"));

    /**
     * GET 인데도 남기는 경로 — Semantic Layer 정의의 열람. 쓰기처럼 경로 하나하나 심지 않고 접두로 잡는다:
     * 새 정의 표면이 붙어도 그 표면을 고치지 않아도 잡혀야 한다.
     */
    private static final String[] DEFINITION_READ_PREFIXES = {
            "/semantic-layer/",
            "/scope/semantic-layer/",
    };

    /** 앞단이 화면의 주기적인 다시 읽기에 싣는 헤더. web_quvi 쪽 이름과 같아야 한다. */
    public static final String HEADER_POLLED = "X-Quvi-Polled";

    /**
     * 열 때 한 번 읽는 것과 같은 GET 인데 화면이 주기적으로 다시 읽기도 하는 경로 — Drift 탭(읽는 중인 DB Source 가 있는 동안)과
     * Training Run 목록(도는 Run 이 있는 동안). 경로로는 처음 읽기와 가를 수 없어 {@link #HEADER_POLLED} 를 실은 호출만 뺀다:
     * 처음 읽기는 사람이 연 열람이라 남는다.
     */
    private static final String[] POLLED_REREAD_PATHS = {
            "/semantic-layer/drift",
            "/semantic-layer/decision-training/runs",
    };

    /** 본문을 이만큼만 받아 요약에 싣는다. 첨부·대용량 업로드는 아예 안 받는다. */
    private static final int MAX_CACHED_BODY_BYTES = 8192;

    // 함정: 문자열 안 반복은 possessive(*+)여야 한다. 탐욕 반복 그룹은 글자마다 스택을 한 칸씩 써서 긴 값(보고서 HTML)에서
    // StackOverflowError 가 나고, 요청이 다 처리된 뒤 이 필터가 500 을 낸다.
    // 문자열 값의 닫는 따옴표는 있어도 없어도 된다 — 본문이 8KB 에서 잘리면 값이 따옴표 없이 끝나는데, 그 반쯤 쓴 값도
    // 비밀이다. 숫자·true·null 같은 문자열이 아닌 값은 3번 그룹 대신 4번 그룹에 잡히고, 객체·목록은 여는 괄호만 5번 그룹에 잡힌다.
    private static final Pattern JSON_MEMBER = Pattern.compile(
            "(\"((?:[^\"\\\\]|\\\\.)*+)\"\\s*:\\s*)(?:\"((?:[^\"\\\\]|\\\\.?)*+)\"?|([^\\s,}\\]\\[{\"]++)|([\\[{]))");

    private final AuditLogService auditLogService;

    private final AuditTargetNamer targetNamer;

    private final ConversationReadTargets conversationReads;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = pathOf(request);
        if ("GET".equalsIgnoreCase(request.getMethod())) {
            return isPolledReread(request, path)
                    || (!isDefinitionRead(path) && conversationReadOf(request).isEmpty());
        }
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        // MCP 표면은 자기 줄을 남기므로 "/mcp/" 아래를 통째로 빼지만, 비밀 카드의 문은 JSON-RPC 가 아니라 콘솔 카드의 [적용]·[취소]와
        // 같은 쓰기다 — 빼면 막힌 시도와 [취소]가 어디에도 남지 않는다.
        if (!McpServer.SECRET_CARD_MATCHER.matches(request)) {
            for (String queryPath : QUERY_PATHS) {
                if (path.startsWith(queryPath)) {
                    return true;
                }
            }
        }
        for (String queryPath : QUERY_EXACT_PATHS) {
            if (path.equals(queryPath)) {
                return true;
            }
        }
        for (String selfRecording : SELF_RECORDING_PATHS) {
            if (path.equals(selfRecording)) {
                return true;
            }
        }
        for (String polled : POLLED_POST_PATHS) {
            if (path.equals(polled)) {
                return true;
            }
        }
        return false;
    }

    // 함정: method 를 먼저 가린다. 대화를 여는 경로는 모두 GET 인데, 다른 method 에서 getParameter 를 부르면 form 본문을
    // 핸들러보다 먼저 소비하고 multipart 는 인가 앞에서 모든 part 를 임시 저장소로 받아 둔다.
    private Optional<Reading> conversationReadOf(HttpServletRequest request) {
        if (!"GET".equalsIgnoreCase(request.getMethod())) {
            return Optional.empty();
        }
        String path = pathOf(request);
        return ConversationReadTargets.match(path, request.getParameter("offset"))
                .or(() -> ConversationReadTargets.matchTranscriptPage(path, request.getParameter("sessionId")))
                .or(() -> conversationReads.matchRowsLink(path))
                .or(() -> conversationReads.matchNotificationResponse(path, request.getParameter("t")));
    }

    // 헤더는 신원과 같은 신뢰(API key)로만 받는다: 브라우저나 session 호출자가 실으면 무시되고 그 호출은 정의 열람으로 남는다.
    private static boolean isPolledReread(HttpServletRequest request, String path) {
        if (request.getHeader(HEADER_POLLED) == null
                || !AuditOrigin.delegated(request, SecurityContextHolder.getContext().getAuthentication())) {
            return false;
        }
        for (String polled : POLLED_REREAD_PATHS) {
            if (path.equals(polled)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDefinitionRead(String path) {
        for (String prefix : DEFINITION_READ_PREFIXES) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        // 본문을 읽는 것은 핸들러다. 여기서 먼저 읽으면 핸들러가 빈 스트림을 본다 — 감싸 두고
        // 핸들러가 읽은 만큼만 뒤에서 들여다본다. GET 은 본문이 없다.
        HttpServletRequest effective = cacheable(request) && !"GET".equalsIgnoreCase(request.getMethod())
                && !keepsBodyOut(request)
                ? new ContentCachingRequestWrapper(request, MAX_CACHED_BODY_BYTES) : request;
        // 소유자 본인이 자기 대화를 여는 것은 남기지 않는다 — 그 열람은 대화가 이미 들고 있다. 남의 것을 여는 것만 남는다.
        Optional<Reading> conversationRead = conversationReadOf(request);
        String owner = conversationRead.flatMap(conversationReads::ownerOf).orElse(null);
        if (owner != null && owner.equals(AuthContext.getCurrentUserIdOrNull())) {
            filterChain.doFilter(request, response);
            return;
        }
        if (conversationRead.isPresent() && followsOpened(request, conversationRead.get())) {
            filterChain.doFilter(request, response);
            return;
        }
        // handler 앞에서 읽는다 — 지우는 요청은 지나간 뒤에 이름을 읽을 행이 없다.
        String target = targetOf(request, conversationRead, owner);
        boolean returned = false;
        try {
            filterChain.doFilter(effective, response);
            returned = true;
        } finally {
            // 예외로 빠져나온 요청은 응답 상태가 아직 기본값(200)일 수 있다 — 받아들여졌다고 읽지 않는다.
            if (!recordedByHandler(request) && !acceptedNotOperation(request)
                    && !(returned && acceptedOwnConversationWrite(request, response))) {
                // 예외로 끝난 요청도 남긴다 — 막힌 조작이 바로 그 모양이다.
                if (request.isAsyncStarted()) {
                    // 비동기로 시작만 하고 돌아온 요청은 응답 상태가 아직 기본값이다 — 끝난 뒤의 상태로 남긴다.
                    recordWhenCompleted(request, response, effective, target);
                } else {
                    record(request, response, effective, target);
                }
            }
        }
    }

    // 함정: 완료 callback 은 요청 스레드가 아니라서 행위자(SecurityContext)·출처(RequestContextHolder)·요청 ID(MDC)를 읽는
    // record 가 빈 값을 본다. 시작할 때 잡아 둔 것을 callback 안에서 되세운다. 타임아웃·오류도 container 가 마지막에 onComplete 로 닫는다.
    private void recordWhenCompleted(HttpServletRequest request, HttpServletResponse response,
                                     HttpServletRequest effective, String target) {
        SecurityContext security = SecurityContextHolder.getContext();
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        request.getAsyncContext().addListener(new AsyncListener() {
            @Override
            public void onComplete(AsyncEvent event) {
                SecurityContext previousSecurity = SecurityContextHolder.getContext();
                RequestAttributes previousAttributes = RequestContextHolder.getRequestAttributes();
                Map<String, String> previousMdc = MDC.getCopyOfContextMap();
                SecurityContextHolder.setContext(security);
                RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
                MDC.setContextMap(mdc == null ? Map.of() : mdc);
                try {
                    record(request, response, effective, target);
                } finally {
                    MDC.setContextMap(previousMdc == null ? Map.of() : previousMdc);
                    RequestContextHolder.setRequestAttributes(previousAttributes);
                    SecurityContextHolder.setContext(previousSecurity);
                }
            }

            @Override
            public void onTimeout(AsyncEvent event) {
            }

            @Override
            public void onError(AsyncEvent event) {
            }

            @Override
            public void onStartAsync(AsyncEvent event) {
                event.getAsyncContext().addListener(this);
            }
        });
    }

    // 연 workflow 화면이 이어 부르는 결과·하위 발화 상세, 연 세션 상세가 이어 부르는 발화 기록 — 한 번 본 것이 여러 줄이 되지
    // 않게 한다. 헤더는 신원과 같은 신뢰(API key)로만 받는다: 브라우저나 session 호출자가 실으면 무시되고 그 호출은 그대로
    // 열기로 남는다.
    private boolean followsOpened(HttpServletRequest request, Reading reading) {
        String openedWorkflow = request.getHeader(ConversationReadTargets.HEADER_OPENED_WORKFLOW);
        String openedSession = request.getHeader(ConversationReadTargets.HEADER_OPENED_SESSION);
        if ((openedWorkflow == null && openedSession == null)
                || !AuditOrigin.delegated(request, SecurityContextHolder.getContext().getAuthentication())) {
            return false;
        }
        return (openedWorkflow != null && conversationReads.followsOpened(reading, openedWorkflow))
                || ConversationReadTargets.followsOpenedSession(reading, openedSession);
    }

    // 기록의 재료를 만드는 것도 기록이다 — 그 실패가 조작으로 올라가면 지나간 요청이 오류로 돌아간다(본문 가리기의 stack
    // overflow 가 처리된 요청을 500 으로 바꾼 적이 있다). 그래서 Error 중 StackOverflowError 까지 여기서 끊는다.
    private String targetOf(HttpServletRequest request, Optional<Reading> conversationRead, String owner) {
        try {
            return conversationRead
                    .flatMap(reading -> ConversationReadTargets.targetOf(reading, owner))
                    .or(() -> targetNamer.nameOf(pathOf(request), versionIdOf(request)))
                    .orElse(request.getRequestURI());
        } catch (RuntimeException | StackOverflowError e) {
            log.error("Audit Log 대상 이름 실패 — 경로로 남긴다: {}", request.getRequestURI(), e);
            return request.getRequestURI();
        }
    }

    private void record(HttpServletRequest request, HttpServletResponse response, HttpServletRequest effective,
                        String target) {
        String action;
        try {
            action = actionOf(request);
        } catch (RuntimeException | StackOverflowError e) {
            log.error("Audit Log 한 일 이름 실패 — 경로로 남긴다", e);
            action = request.getMethod() + " " + request.getRequestURI();
        }
        String summary;
        try {
            // 함정: 감싸지 않는 것만으로는 모자란다 — form 본문이면 summaryOf 의 getParameterMap 이 핸들러가 읽지 않은 본문을
            // 파라미터로 읽어 싣는다. 이 경로는 요약을 아예 만들지 않는다.
            // 알림의 [응답하기] 링크는 질의 값 t 그 자체다 — 실으면 7일 동안 열리는 링크가 Audit Log 의 수명으로 남는다. 그 링크가
            // 가리키는 workflow 는 대상 칸이 이미 밝힌다.
            summary = keepsBodyOut(request) || ConversationReadTargets.isNotificationResponse(pathOf(request))
                    ? null : summaryOf(effective);
        } catch (RuntimeException | StackOverflowError e) {
            log.error("Audit Log 요청 요약 실패 — 요약 없이 남긴다: {}", action, e);
            summary = SUMMARY_UNAVAILABLE;
        }
        if (request.getAttribute(NOTE_ATTRIBUTE) instanceof String note && !note.isBlank()) {
            summary = summary == null ? note : summary + " " + note;
        }
        if (request.getAttribute(TARGET_ATTRIBUTE) instanceof String named && !named.isBlank()) {
            target = named;
        }
        boolean allowed = response.getStatus() < 400;
        String reason = allowed ? null : "HTTP " + response.getStatus();
        if (request.getAttribute(REFUSED_ATTRIBUTE) instanceof String refused && !refused.isBlank()) {
            allowed = false;
            reason = refused;
        }
        if (request.getAttribute(ACTOR_ATTRIBUTE) instanceof String actor && !actor.isBlank()) {
            auditLogService.recordAs(actor, action, target, allowed, reason, summary);
        } else {
            auditLogService.record(action, target, allowed, reason, summary);
        }
    }

    /**
     * 지금 받는 요청을 거절로 표시한다({@link #REFUSED_ATTRIBUTE}) — 요청 스레드에서 부른다. 요청 밖이면 아무것도 하지 않고, 공통
     * 입구가 남기지 않는 요청(MCP 표면 등)에 세운 표시는 읽는 이가 없다.
     */
    public static void markRefused(String reason) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null) {
            request.setAttribute(REFUSED_ATTRIBUTE, reason, RequestAttributes.SCOPE_REQUEST);
        }
    }

    /** 지금 받는 요청의 Target 을 세운다({@link #TARGET_ATTRIBUTE}) — 요청 스레드에서 부른다. 요청 밖(agent tool 호출)이면 아무것도 하지 않는다. */
    public static void markTarget(String target) {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        if (request != null) {
            request.setAttribute(TARGET_ATTRIBUTE, target, RequestAttributes.SCOPE_REQUEST);
        }
    }

    /** 요약을 만들지 못한 줄의 요약 칸 — 비우면 "실린 것이 없었다" 로 읽힌다. */
    static final String SUMMARY_UNAVAILABLE = "(request summary unavailable)";

    // 핸들러 패턴은 DispatcherServlet 이 핸들러를 고를 때 선다 — 인가에서 막힌 요청에는 없다.
    private static boolean recordedByHandler(HttpServletRequest request) {
        String path = pathOf(request);
        for (Pattern handedOver : RECORDED_ONCE_HANDED_OVER_PATHS) {
            if (handedOver.matcher(path).matches()) {
                return Boolean.TRUE.equals(request.getAttribute(HANDED_OVER_ATTRIBUTE));
            }
        }
        if (request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) == null) {
            return false;
        }
        for (String handled : RECORDED_BY_HANDLER_PATHS) {
            if (path.equals(handled)) {
                return true;
            }
        }
        return false;
    }

    // 핸들러에 닿았다는 것은 인가를 지났다는 뜻이다 — 막힌 요청에는 패턴이 없어 남는다.
    private static boolean acceptedNotOperation(HttpServletRequest request) {
        if (request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) == null) {
            return false;
        }
        String path = pathOf(request);
        for (String notOperation : NOT_OPERATION_PATHS) {
            if (path.equals(notOperation)) {
                return true;
            }
        }
        return false;
    }

    private static boolean keepsBodyOut(HttpServletRequest request) {
        String path = pathOf(request);
        for (Pattern kept : BODY_KEPT_OUT_PATHS) {
            if (kept.matcher(path).matches()) {
                return true;
            }
        }
        return false;
    }

    private static boolean acceptedOwnConversationWrite(HttpServletRequest request, HttpServletResponse response) {
        if (response.getStatus() >= 400 || !"POST".equalsIgnoreCase(request.getMethod())) {
            return false;
        }
        String path = pathOf(request);
        for (Pattern write : OWN_CONVERSATION_WRITES) {
            if (write.matcher(path).matches()) {
                return true;
            }
        }
        return false;
    }

    /** 멀티파트·바이너리는 안 감싼다 — 요약에 실을 것이 없고 메모리만 쓴다. */
    private static boolean cacheable(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType == null
                || (!contentType.startsWith("multipart/") && !contentType.startsWith("application/octet-stream"));
    }

    /**
     * 한 일 — method 와 핸들러가 걸린 경로 패턴이다({@code POST /universes/{id}/delete}). 사람이 읽는
     * 이름이 없으면(인가에서 막혀 핸들러까지 못 간 요청) 앱-상대 경로를 남긴다.
     */
    private static String actionOf(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return request.getMethod().toUpperCase(Locale.ROOT) + " "
                + (pattern instanceof String s && !s.isBlank() ? s : pathOf(request));
    }

    // 목록도 Action 도 앱-상대 경로다. getRequestURI 는 context-path(기본 /v3)를 달고 와 목록과 하나도 안
    // 맞고, 인가에서 막혀 핸들러 패턴이 없는 줄만 통과한 줄과 다른 접두를 갖게 된다.
    private static String pathOf(HttpServletRequest request) {
        return UrlPathHelper.defaultInstance.getPathWithinApplication(request);
    }

    // 질의 문자열에서만 읽는다 — getParameter 는 form 본문이면 handler 보다 먼저 본문을 소비한다.
    private static String versionIdOf(HttpServletRequest request) {
        String query = request.getQueryString();
        return query == null ? null
                : UriComponentsBuilder.newInstance().query(query).build().getQueryParams().getFirst("versionId");
    }

    private static String summaryOf(HttpServletRequest request) {
        StringJoiner joiner = new StringJoiner(" ");
        for (Map.Entry<String, String[]> param : request.getParameterMap().entrySet()) {
            for (String value : param.getValue()) {
                joiner.add(param.getKey() + "=" + AuditLogService.maskIfSecret(param.getKey(), value));
            }
        }
        // form 본문은 붙이지 않는다 — wrapper 가 form POST 의 파라미터를 캐시에 원문(name=value&…)으로 되써 두는데, 그
        // 값들은 위 파라미터 목록에 이미 가려 실렸고 maskBody 는 JSON 만 가린다(OAuth token·introspect 가 그 모양이다).
        if (request instanceof ContentCachingRequestWrapper wrapper && !isForm(request)) {
            byte[] body = wrapper.getContentAsByteArray();
            if (body.length > 0) {
                joiner.add(maskBody(new String(body, StandardCharsets.UTF_8)));
            }
        }
        String summary = joiner.toString();
        return summary.isEmpty() ? null : summary;
    }

    private static boolean isForm(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null
                && contentType.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded");
    }

    /**
     * JSON 본문에서 비밀 이름이 붙은 값을 표식으로 바꾼다. 이름·값 짝({@code {"name":"Authorization","value":…}})은
     * {@code name} 이 자격증명 헤더면 같은 객체의 {@code value} 도 가린다.
     *
     * <p>왜 파싱하지 않는가: 본문은 잘려 있을 수 있어 JSON 으로 안 읽히는 것이 정상이고, 파싱에
     * 실패하면 통째로 버리게 된다. 문자열 치환은 잘린 본문에서도 같은 일을 한다.
     */
    private static String maskBody(String body) {
        // 이름 판정은 maskIfSecret·isCredentialHeader 에 맡긴다 — 여기 따로 목록을 두면 두 목록이 갈라진다.
        int[] owner = enclosingObjects(body);
        Set<Integer> credentialPairs = new HashSet<>();
        Matcher names = JSON_MEMBER.matcher(body);
        while (names.find()) {
            if ("name".equals(names.group(2)) && AuditLogService.isCredentialHeader(names.group(3))) {
                credentialPairs.add(owner[names.start()]);
            }
        }
        Matcher matcher = JSON_MEMBER.matcher(body);
        StringBuilder masked = new StringBuilder();
        int copied = 0;
        while (matcher.find()) {
            boolean container = matcher.group(5) != null;
            String value = container ? "-" : matcher.group(3) != null ? matcher.group(3) : matcher.group(4);
            boolean pairValue = "value".equals(matcher.group(2)) && credentialPairs.contains(owner[matcher.start()]);
            if (!pairValue && !AuditLogService.MASKED.equals(AuditLogService.maskIfSecret(matcher.group(2), value))) {
                continue;
            }
            int end = container ? endOfContainer(body, matcher.end() - 1) : matcher.end();
            masked.append(body, copied, matcher.start()).append(matcher.group(1))
                    .append('"').append(AuditLogService.MASKED).append('"');
            copied = end;
            matcher.region(end, body.length());
        }
        return masked.append(body, copied, body.length()).toString();
    }

    // 자리마다 그 자리를 감싼 가장 안쪽 '{' 의 자리, 없으면 -1. 짝의 name 과 value 가 같은 객체인지 이것으로 본다.
    private static int[] enclosingObjects(String body) {
        int[] owner = new int[body.length()];
        // '[' 도 쌓는다 — 그래야 ']' 가 목록을 닫고 바깥 객체로 돌아간다. 목록 바로 안에는 이름 붙은 값이 없다.
        Deque<Integer> open = new ArrayDeque<>();
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < body.length(); i++) {
            owner[i] = open.isEmpty() ? -1 : open.peek();
            char c = body.charAt(i);
            if (escaped) {
                escaped = false;
            } else if (inString) {
                escaped = c == '\\';
                inString = c != '"';
            } else if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                open.push(i);
            } else if ((c == '}' || c == ']') && !open.isEmpty()) {
                open.pop();
            }
        }
        return owner;
    }

    // 잘려서 닫히지 않은 값은 본문 끝까지 가린다 — 반쯤 쓴 값도 비밀이다.
    private static int endOfContainer(String body, int open) {
        int depth = 0;
        boolean inString = false;
        for (int i = open; i < body.length(); i++) {
            char c = body.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                depth++;
            } else if ((c == '}' || c == ']') && --depth == 0) {
                return i + 1;
            }
        }
        return body.length();
    }
}
