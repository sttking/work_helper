package com.daquv.quvi.service.audit;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.audit.AuditActionKindCounts;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.repository.AuditLogQueryRepository;
import com.daquv.quvi.util.ListSort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Audit Log을 남기고 읽는다.
 *
 * <p>invariant: <b>기록 실패는 본 동작을 막지 않는다</b>. 여기서 예외를 위로 올리면 기록 장치의
 * 장애가 권한 변경을 막고, 그 장애를 고치려는 조작까지 함께 막힌다. 다만 조용히 삼키지도 않는다 —
 * 실패는 로그에 남는다.
 *
 * <p>invariant: 기록은 <b>자기 트랜잭션</b>에서 커밋된다({@link AuditLogWriter}). 본 동작과 같은
 * 트랜잭션에 얹으면 막힌 조작의 롤백이 그 조작을 막았다는 기록까지 걷어간다 — 남겨야 하는 쪽이
 * 바로 그 줄이다.
 *
 * <p>행위자를 인자로 받는 자리가 있는 이유: 범위 배정처럼 사람이 아닌 것이 한 조작이 있고
 * (조건이 옮긴다), 로그인 실패처럼 아직 인증이 안 선 자리가 있다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditLogService {

    /** 문에 들어온 것 — 대상 자리에 들어온 수단이 앉는다. */
    public static final String ACTION_LOGIN = "login";

    /** 문에서 나간 것 — 대상 자리에 끝난 까닭({@code user}·{@code timeout})이 앉는다. */
    public static final String ACTION_LOGOUT = "logout";

    /**
     * quvi-data 가 직접 받는 로그인의 수단. 앞단이 끝낸 로그인({@code oidc}·{@code pre-authenticated}·{@code link})
     * 은 그쪽이 수단을 실어 보내므로 여기 상수가 없다 — 모듈이 달라 공유할 자리가 없다.
     */
    public static final String MEANS_PASSWORD = "password";

    /** 비밀번호 뒤에 2차 인증(TOTP 코드)까지 통과한 로그인. */
    public static final String MEANS_PASSWORD_TOTP = "password+totp";

    /** 비밀번호 뒤에 복구 코드로 2차 인증을 대신한 로그인. */
    public static final String MEANS_PASSWORD_RECOVERY = "password+recovery-code";

    /** 비밀번호는 맞았으나 2차 인증에서 멈춘 시도. */
    public static final String MEANS_SECOND_FACTOR = "second-factor";

    /** 배포 설정이 기동 때 2차 인증 등록을 풀어 준 일. 대상은 풀린 사람이다 — 운영자가 화면에서 푼 것은 공통 입구가 남긴다. */
    public static final String ACTION_SECOND_FACTOR_RESET = "second-factor.reset";

    /** MCP 관리 연결의 handshake — key 에 자칭 신원(user id + passcode)을 실어 들어온다. */
    public static final String MEANS_MCP = "mcp";

    /** 범위 배정 — 사람이 옮긴 것과 조건이 옮긴 것이 같은 한 일로 남는다. */
    public static final String ACTION_UNIVERSE_ASSIGN = "universe.assign";

    /** 조건이 옮긴 줄의 행위자. 부른 사람을 적으면 그 사람이 하지 않은 일이 그 사람 것이 된다. */
    public static final String ACTOR_ASSIGNMENT_CONDITION = "assignment-condition";

    /** branch 를 닫은 것 — 방치 규칙이 닫은 줄이 이 Action 으로 남는다. */
    public static final String ACTION_BRANCH_CLOSE = "branch.close";

    /** 공통 입구를 타지 않는 Branch 작업(MCP {@code /branch} prompt) — 화면의 같은 작업과 같은 Branch 갈래로 읽힌다. */
    public static final String ACTION_BRANCH_CREATE = "branch.create";
    public static final String ACTION_BRANCH_SWITCH = "branch.switch";

    /** ExecuteSql 이 받은 읽기 전용이 아닌 문장의 줄 — 바꾸면 남은 줄이 Write 갈래에서 빠진다. */
    public static final String ACTION_WRITE = "write.ExecuteSql";

    /** Query Guard 야간 cycle 의 Action 접두 — 뒤에 단계(start·resume)가 붙는다. */
    public static final String ACTION_QUERY_GUARD_CYCLE = "query-guard.cycle.";

    /** 규칙이 닫은 줄의 행위자. 규칙을 쓴 사람을 적으면 그 사람이 누른 적 없는 일이 그 사람 것이 된다. */
    public static final String ACTOR_BRANCH_AUTO_CLOSE = "branch-auto-close";

    /**
     * Prospector 가 남긴 줄의 행위자. 읽은 turn 의 주인을 적으면 그 사람이 부른 적 없는 Suggest 도구가 그 사람 것이 된다 —
     * 그 사람의 신원은 읽을 범위를 정할 뿐이다.
     */
    public static final String ACTOR_PROSPECTOR = "prospector";

    /** 보관 기간이 지난 줄을 지운 일 — 대상 자리에 자른 시각이, 요약에 지운 줄 수가 앉는다. */
    public static final String ACTION_AUDIT_LOG_PURGE = "audit-log.purge";

    /** 보관 기간 정리의 행위자. 설정을 정한 사람을 적으면 그 사람이 누른 적 없는 삭제가 그 사람 것이 된다. */
    public static final String ACTOR_AUDIT_LOG_RETENTION = "audit-log-retention";

    /** 보관 기간이 지난 대화·trace 를 지운 일 — 대상 자리에 자른 시각이, 요약에 지운 수가 앉는다. */
    public static final String ACTION_CONVERSATION_PURGE = "conversation.purge";

    /** 대화 보관 기간 정리의 행위자 — {@link #ACTOR_AUDIT_LOG_RETENTION} 과 같은 까닭으로 사람을 적지 않는다. */
    public static final String ACTOR_CONVERSATION_RETENTION = "conversation-retention";

    /** 값 대신 이 표식이 앉는다. */
    public static final String MASKED = "***";

    /**
     * 이름에 이 조각이 들어간 값은 비밀로 본다. 비교 전에 이름에서 구분자를 떼므로
     * {@code api_key}·{@code API-KEY}·{@code apiKey} 가 모두 같은 이름이다.
     */
    private static final String[] SECRET_NAME_PARTS = {
            "password", "passwd", "pwd", "secret", "apikey", "credential",
            // Signup Code 는 그 코드의 역할을 주는 열쇠다 — 저장도 hash 만 한다. "code" 로 넓히면 errorCode 까지 가린다.
            "signupcode"
    };

    // 꼬리만 본다 — 조각으로 찾으면 stopwords·maxTokens·botAgentSteps 같은 이름까지 가린다.
    // "tokens" 로 끝나는 이름은 LLM 출력·문맥 한도라 보여야 한다.
    private static final String[] SECRET_NAME_SUFFIXES = {"pw", "token", "otp"};

    // 이름이 통째로 같을 때만 — OAuth 인가 코드와 그 PKCE 검증값, Pipeline 원천 key, Guardrail 시험 문장(실데이터를 그대로 붙여 넣는다).
    // 조각("code")으로 넓히면 errorCode 까지, 조각("sourcekey")으로 넓히면 저장 여부일 뿐인 sourceKeySet 까지 가린다.
    private static final Set<String> SECRET_NAMES = Set.of("code", "codeverifier", "sourcekey", "testsentence");

    // 이름만으로 자격증명이 분명한 HTTP 헤더 — 위 조각에 안 걸리지만 값은 그 자체로 열쇠다.
    // maskIfSecret 과 같은 자리에서 보므로 구분자를 뗀 이름이다.
    private static final Set<String> CREDENTIAL_HEADERS = Set.of("authorization", "proxyauthorization", "cookie");

    private final AuditLogQueryRepository auditLogQueryRepository;

    private final AuditLogWriter auditLogWriter;

    /** 지금 인증된 사람이 한 조작. 인증이 없으면 {@code anonymous} 로 남는다. */
    public void record(String action, String target, boolean allowed, String reason, String requestSummary) {
        recordAs(currentActorOrAnonymous(), action, target, allowed, reason, requestSummary);
    }

    /**
     * 행위자를 명시해 남긴다 — 사람이 아닌 것이 한 조작과 인증이 아직 안 선 자리가 쓴다.
     *
     * <p>예외를 던지지 않는다.
     */
    public void recordAs(String actor, String action, String target, boolean allowed, String reason,
                         String requestSummary) {
        recordAs(actor, action, target, allowed, reason, requestSummary, null);
    }

    /** @param universeId 그 호출 때 행위자가 선 Universe — 모르면 null */
    public void recordAs(String actor, String action, String target, boolean allowed, String reason,
                         String requestSummary, Long universeId) {
        try {
            // 출처는 호출자가 안 넘긴다 — 요청 스레드에서 부르면 여기서 읽고, 아니면 비어 있다. 호출 자리마다 심으면
            // 새 자리가 빠뜨린다(AU-I4).
            AuditOrigin origin = currentOrigin();
            auditLogWriter.write(AuditLog.builder()
                    .actor(actor == null || actor.isBlank() ? "anonymous" : actor)
                    .action(action)
                    .target(target)
                    .allowed(allowed)
                    .reason(reason)
                    .requestSummary(requestSummary)
                    .clientIp(origin.clientIp())
                    .channel(origin.channel())
                    .requestId(origin.requestId())
                    .userAgent(origin.userAgent())
                    .tokenId(origin.tokenId())
                    .actingClient(origin.actingClient())
                    .universeId(universeId)
                    .build());
        } catch (Exception e) {
            // 막지 않는다. 다만 보이게 한다 — 조용히 삼키면 기록이 비는 동안 아무도 모른다.
            log.error("Audit Log 실패: action={} target={} allowed={}", action, target, allowed, e);
            return;
        }
        handOver();
    }

    // 요청을 받는 중에 남긴 줄은 그 요청을 공통 입구에서 넘겨받는다 — 처리기가 줄을 남기기 전에 넘기면 그 앞에서 줄 없이 던진 거절이
    // 어디에도 없게 되고, 끝난 뒤에만 넘기면 거절이 두 줄이 된다. 그래서 줄이 선 바로 그 자리에서 넘긴다. 입구는 이 표식을 넘겨받는
    // 경로(AuditLogFilter.RECORDED_ONCE_HANDED_OVER_PATHS)에서만 읽으므로 다른 요청 안에서 남는 줄이 그 요청의 입구 줄을 지우지 않는다.
    private static void handOver() {
        try {
            RequestAttributes request = RequestContextHolder.getRequestAttributes();
            if (request != null) {
                request.setAttribute(AuditLogFilter.HANDED_OVER_ATTRIBUTE, Boolean.TRUE,
                        RequestAttributes.SCOPE_REQUEST);
            }
        } catch (RuntimeException e) {
            // 끝난 요청의 객체(비동기 완료 뒤 입구가 남기는 줄) — 넘겨받을 입구가 이미 지나갔다.
            log.debug("Audit Log 넘김 표식을 세우지 못함: {}", e.toString());
        }
    }

    @Transactional(readOnly = true)
    public Search search(AuditLogCondition condition, int page, int size) {
        return search(condition, null, page, size);
    }

    /** {@code sort} 는 요청에 실려 온 {@code 열,방향} 그대로다 — 모르는 값은 최신순. */
    @Transactional(readOnly = true)
    public Search search(AuditLogCondition condition, String sort, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = safeSize(size);
        ListSort.Resolved<ListSort.Property> resolved = AuditLogQueryRepository.SORT.resolve(sort);
        var rows = auditLogQueryRepository.find(condition, resolved, safePage, safeSize);
        // 갈래별 건수는 갈래 조건을 뺀 채 센다 — 걸면 고른 갈래 말고는 전부 0 이 되어 고를 근거가 사라진다.
        var counts = auditLogQueryRepository.count(condition.withoutKind());
        return new Search(rows.content(), rows.total(), safePage, safeSize, counts, resolved.param());
    }

    public record Search(List<AuditLog> rows, long total, int page, int size,
                         AuditActionKindCounts counts, String sort) {}

    /** 그 page 의 줄만 — 건수는 {@link #counts} 가 따로 센다. page·size·정렬은 {@link #search} 와 같게 고친다. */
    @Transactional(readOnly = true)
    public Rows rows(AuditLogCondition condition, String sort, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = safeSize(size);
        ListSort.Resolved<ListSort.Property> resolved = AuditLogQueryRepository.SORT.resolve(sort);
        return new Rows(auditLogQueryRepository.page(condition, resolved, safePage, safeSize), safePage, safeSize,
                resolved.param());
    }

    /** 갈래별 건수 — {@link #search} 와 같이 갈래 조건을 뺀 채 센다. */
    @Transactional(readOnly = true)
    public AuditActionKindCounts counts(AuditLogCondition condition) {
        return auditLogQueryRepository.count(condition.withoutKind());
    }

    public static int safeSize(int size) {
        return Math.min(Math.max(size, 1), 200);
    }

    public record Rows(List<AuditLog> rows, int page, int size, String sort) {}

    /** 이름이 비밀을 가리키면 값 대신 표식. 판정은 이름만 본다 — 값의 모양으로 맞히려 들지 않는다. */
    public static String maskIfSecret(String name, String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        String normalized = name == null ? ""
                : name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        for (String part : SECRET_NAME_PARTS) {
            if (normalized.contains(part)) {
                return MASKED;
            }
        }
        for (String suffix : SECRET_NAME_SUFFIXES) {
            if (normalized.endsWith(suffix)) {
                return MASKED;
            }
        }
        // 헤더를 이름→값 map 으로 적으면(Pipeline 의 HTTP 원천) 헤더 이름이 곧 값의 이름이다.
        return SECRET_NAMES.contains(normalized) || CREDENTIAL_HEADERS.contains(normalized) ? MASKED : value;
    }

    /**
     * 헤더 이름이 자격증명을 가리키는가 — Webhook 정의는 이 이름을 비밀로 두지 않으면 거절하고, 요청 요약은 이름·값 짝에서
     * 이 이름이 붙은 값을 가린다. 거절된 요청도 본문째 남으므로 두 판정이 갈라지면 거절의 이유인 비밀이 Audit Log 에 남는다.
     */
    public static boolean isCredentialHeader(String name) {
        return MASKED.equals(maskIfSecret(name, "x"));
    }

    /**
     * tool 호출 인자 하나를 요청 요약에 실을 글자로 — 이름이 비밀이면 값 대신 표식이고, 값이 객체·목록이면 안쪽 이름까지 깊이마다
     * 같은 판정으로 가린다. 공통 입구는 JSON 본문의 안쪽 이름도 가리므로, 위 이름만 보면 두 입구가 같은 비밀을 다르게 다룬다.
     */
    public static String maskArgument(String name, Object value) {
        if (value == null || value instanceof String || !(value instanceof Map<?, ?> || value instanceof Collection<?>)) {
            return maskIfSecret(name, String.valueOf(value));
        }
        return MASKED.equals(maskIfSecret(name, "-")) ? MASKED : String.valueOf(maskedCopy(value));
    }

    private static Object maskedCopy(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            boolean credentialPair = map.get("name") instanceof String header && isCredentialHeader(header);
            map.forEach((key, inner) -> {
                String name = String.valueOf(key);
                boolean secret = inner != null && !String.valueOf(inner).isEmpty()
                        && (MASKED.equals(maskIfSecret(name, "-")) || credentialPair && "value".equals(name));
                out.put(name, secret ? MASKED : maskedCopy(inner));
            });
            return out;
        }
        if (value instanceof Collection<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            list.forEach(inner -> out.add(maskedCopy(inner)));
            return out;
        }
        return value;
    }

    // 출처를 읽다 실패해도(끝난 요청의 객체) 줄은 남긴다 — 출처만 빈다.
    private static AuditOrigin currentOrigin() {
        try {
            return AuditOrigin.current();
        } catch (RuntimeException e) {
            log.warn("Audit Log 출처를 읽지 못해 비워 둡니다: {}", e.toString());
            return AuditOrigin.NONE;
        }
    }

    private static String currentActorOrAnonymous() {
        try {
            String userId = AuthContext.getCurrentUserIdOrNull();
            return userId != null ? userId : "anonymous";
        } catch (Exception e) {
            return "anonymous";
        }
    }
}
