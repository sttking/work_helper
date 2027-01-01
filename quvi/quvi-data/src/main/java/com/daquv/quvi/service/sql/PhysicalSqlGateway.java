package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sql.write.WriteRowRules;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShaping;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.SemanticRewrite;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;
import com.daquv.quvi.service.sql.analyze.WriteSchemaQualifier;
import com.daquv.quvi.service.sql.rule.StatementRules;
import com.daquv.quvi.util.SqlText;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 시스템이 <b>물리 이름으로 직접 조립한</b> 문장의 관문.
 *
 * <p>이름 해소도 값 해소도 걸지 않는다 — 물리 이름으로 쓴 문장을 전개하면 뜻이 바뀐다. 성능을
 * 재려고 적은 문장은 재는 대상 자체가 달라지고, 운영자가 물리 표로 적은 수집 문장은 다른 표를
 * 가리킬 수 있다. 나머지 — 포맷 치환과 암호화 표시 — 는 Semantic SQL 과 똑같이 건다: 둘은 어휘가 아니라
 * 실행 시점과 연결의 것이라, 빼면 같은 문장이 어느 화면에서 도느냐에 따라 다른 문장으로 나간다.
 * 암호화 표시는 셰이핑 바로 앞이고, 셰이핑을 건너뛰는 {@link #unshaped} 에서는 셰이핑이 섰을 자리다.
 *
 * <p><b>권한 셰이핑은 어휘가 아니라 행의 행선지가 가른다.</b> 물리 문장이라도 그 행이 사람에게
 * 가면 셰이핑을 거친다({@link #shaped}). 안 가는 문장만 {@link #unshaped} 로 서고, 그때는
 * <b>왜 안 가는지를 그 자리에 적어야 한다</b>: 권한 축 밖의 경로는 만들기 쉽고 지우기 어려워,
 * 근거가 없으면 그 뒤로 아무도 그것이 의도인지 누락인지 판정할 수 없다. 근거를 요구하면 판정이
 * 거기서 끝나고, 그 경로가 나중에 사람에게 행을 돌려주도록 바뀔 때 근거가 먼저 거짓이 된다.
 *
 * <p><b>그리고 그 문장은 누군가의 권한으로 나간다.</b> 셰이핑 밖에 선다는 것이 아무 권한도 안 탄다는
 * 뜻은 아니라, {@link #unshaped} 는 근거와 함께 <b>담당자</b>도 받는다 — 비우면 그 권한이 무엇을 읽을
 * 수 있는지를 전송 경계가 우리와 무관하게 정한다.
 *
 * <p>⛔ Semantic Layer 어휘로 쓰인 문장을 여기 태우지 말 것 — 그 문장은 이름을 안 풀면 실행조차 되지
 * 않으며 {@link SemanticSqlGateway} 를 지난다. 사람이 승인하는 쓰기만 예외다: 그 이름은 어휘와 상관없이
 * {@link #postProcessWrite} 가 푼다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PhysicalSqlGateway {

    private final SqlServiceFactory sqlServiceFactory;
    /**
     * 셰이핑은 <b>부를 때</b> 푼다. 셰이핑 스택이 Semantic Layer version 관리까지 거슬러 올라가는데, 이
     * 관문을 쓰는 쪽 대부분은 셰이핑을 안 타는 큐레이션 경로라 — 그 경로가 version 관리를 기동
     * 시점에 끌어오면 의존이 한 바퀴를 돈다.
     */
    private final ObjectProvider<AccessShapingService> accessShaping;

    /**
     * 셰이핑까지 마친 물리 문장. 거부면 {@code sql} 이 null 이다.
     *
     * @param accessRefusal 권한 셰이핑의 거부면 그 응답 등급({@link AccessDenialGrade}), 아니면 null — 읽기 전용 판정·암호화
     *                      표시의 거부는 권한 거부가 아니다
     */
    public record Shaped(ExecutableSql sql, String rejectReason, boolean accessApplied,
            List<String> placeholders, Set<String> distortionContexts, List<AccessShaper.AppliedRule> accessRules,
            String accessRefusal) {

        public Shaped {
            placeholders = placeholders == null ? List.of() : List.copyOf(placeholders);
            distortionContexts = distortionContexts == null ? Set.of() : Set.copyOf(distortionContexts);
            accessRules = accessRules == null ? List.of() : List.copyOf(accessRules);
        }

        public Shaped(ExecutableSql sql, String rejectReason, boolean accessApplied,
                List<String> placeholders, Set<String> distortionContexts, List<AccessShaper.AppliedRule> accessRules) {
            this(sql, rejectReason, accessApplied, placeholders, distortionContexts, accessRules, null);
        }

        public Shaped(ExecutableSql sql, String rejectReason, boolean accessApplied,
                List<String> placeholders, Set<String> distortionContexts) {
            this(sql, rejectReason, accessApplied, placeholders, distortionContexts, List.of());
        }

        static Shaped accessRefused(String reason, String grade) {
            return new Shaped(null, reason, false, List.of(), Set.of(), List.of(), grade);
        }

        public boolean rejected() {
            return rejectReason != null;
        }
    }

    /**
     * 사람에게 행을 돌려주는 물리 문장 — 포맷 치환 · 읽기 전용 판정 · 암호화 표시 · 권한 셰이핑을 거친다.
     *
     * @param shaper 호출자가 이미 든 셰이퍼. {@code null} 이면 이 연결의 Universe main 규칙으로 건다
     */
    public Shaped shaped(String sql, DbSource connection, String userId,
            SqlExecutionOption option, String logCtx, AccessShaper shaper) {
        requireStatement(sql);
        String formatted = GoldSqlTemplateResolver.resolveWithTrace(sql).sql();
        SqlReadOnlyGuard.Verdict verdict = verdictFor(formatted, connection);
        if (!verdict.passed()) {
            return new Shaped(null, verdict.reason(), false, List.of(), Set.of());
        }
        AccessShapingService shaping0 = accessShaping.getObject();
        // 암호화 표시가 셰이퍼의 manifest 를 읽는다 — PROXY 면 셰이핑보다 먼저 여기서 들고, 셰이핑도 그것으로 건다.
        boolean heldHere = shaper == null && isProxy(connection);
        AccessShaper held;
        try {
            held = heldHere ? connectionShaper(connection, userId, logCtx) : shaper;
        } catch (ShaperUnavailable e) {
            return Shaped.accessRefused(AccessShapingService.SHAPING_FAILED_REASON, AccessDenialGrade.ACCESS_REJECTED);
        }
        if (heldHere && held == null) {
            Optional<AccessShaping> refused = shaping0.withoutMain(connection, userId, option, logCtx);
            if (refused.isPresent()) {
                return Shaped.accessRefused(refused.get().reason(), AccessDenialGrade.of(refused.get()));
            }
        }
        RequestAttributes attributes = RequestAttributeContext.current();
        EncWrapper.Result enc = markEncryption(formatted, connection, userId, held, logCtx);
        if (enc.isRejected()) {
            // 테이블 거부는 셰이핑 안에서야 판정되지만 이 거부보다 앞선다 — 이 문구는 물리 테이블 이름을 싣는다.
            Optional<AccessShaping> denial =
                    shaping0.tableDenial(formatted, held, connection, option, logCtx, attributes, userId);
            if (denial.isPresent()) {
                return Shaped.accessRefused(denial.get().reason(), AccessDenialGrade.of(denial.get()));
            }
            return new Shaped(null, enc.rejection(), false, List.of(), Set.of());
        }
        String wrapped = enc.sql();
        AccessShaping shaping = held != null || heldHere
                ? shaping0.shape(wrapped, held, connection, option, logCtx, attributes, userId)
                : shaping0.shapeForConnection(wrapped, connection, userId, option, logCtx, attributes);
        if (shaping.rejected()) {
            return Shaped.accessRefused(
                    shaping.reason() != null && !shaping.reason().isBlank()
                            ? shaping.reason()
                            : "Access Rule 때문에 이 데이터를 조회할 수 없습니다.",
                    AccessDenialGrade.of(shaping));
        }
        // 걸린 규칙을 들고 나간다 — 행을 사람에게 돌려주는 표면은 고지와 함께 규칙 이름표를 싣는다.
        return new Shaped(new ExecutableSql(shaping.sqlToExecute(wrapped), enc.toRequestParams(), wrapped), null,
                shaping.applied(), shaping.placeholders(), shaping.distortionContexts(), shaping.rules());
    }

    /**
     * 행이 사람에게 가지 않는 물리 문장.
     *
     * @param reason           왜 이 문장이 권한 축 밖에 서는가. 빈 문자열 금지 — 판정을 유예하는
     *                         자리를 만들지 않는다
     * @param operatorUserId   누구의 권한으로 나가는가. 빈 문자열 금지 — 셰이핑을 안 거치는 것과
     *                         주체가 없는 것은 다른 말이고, 비운 주체는 전송 경계가 정한다. 담당자가
     *                         <b>지금 유효한지</b>는 여기서 보지 않는다: 무효의 귀결이 경로마다
     *                         다르므로(수집 실패 · 원천 읽기 중단 · pool 정지) 그 판정은 호출자가
     *                         {@link DesignatedOperator} 로 먼저 하고 자기 실패 자리에 남긴다
     * @throws IllegalArgumentException 근거나 담당자가 비었거나, 문장이 읽기 전용·단일 문장이 아니거나, PROXY
     *                                  연결에서 암호화 컬럼 자리를 감쌀 수 없을 때
     */
    public ExecutableSql unshaped(String sql, DbSource connection, String reason,
                                  String operatorUserId) {
        return unshaped(sql, "", "", connection, reason, operatorUserId, null);
    }

    /**
     * 시스템이 물리 이름으로 짠 문장이 읽는 테이블의 관계형 형태를 찾을 자리.
     *
     * @param versionId        관계형 형태를 읽을 Semantic Layer version
     * @param universeSourceId 문장이 나갈 DB Source 의 binding
     */
    public record RelationAddress(Long versionId, Long universeSourceId) {
    }

    /**
     * {@link #unshaped(String, DbSource, String, String)} 의 문장에 관계형 형태를 넣어 내보낸다. 사람이 쓴 문장에는 쓰지 말 것 —
     * 인자를 이미 적었을 수 있어 두 번 붙는다.
     *
     * @throws Rejected 관계형 형태를 넣을 수 없을 때 — 인자가 Request Attribute 를 요구하는데 채울 쪽이 없는 경우를 포함한다
     */
    public ExecutableSql unshaped(String sql, DbSource connection, String reason, String operatorUserId,
                                  RelationAddress address) {
        ExecutableSql marked = unshaped(sql, connection, reason, operatorUserId);
        AccessShaping formed = accessShaping.getObject().relationForm(marked.sql(), connection, address.versionId(),
                operatorUserId, address.universeSourceId());
        if (formed.rejected()) {
            throw new Rejected(SqlReadOnlyGuard.Verdict.unjudged(formed.reason()), formed.reason());
        }
        // 인자는 규칙 본문이다 — Query Guard 가 다른 요청자에게 보일 본문에는 넣기 전 문장을 둔다.
        return formed.applied() ? new ExecutableSql(formed.sql(), marked.proxyParams(), marked.sql()) : marked;
    }

    /**
     * {@link #unshaped(String, DbSource, String, String)} 의 문장을 시스템이 조립한 바깥 SELECT 로 감싸 내보낸다 — {@code before + 문장 + after}.
     *
     * <p>포맷 치환과 읽기 전용 판정은 문장에만, 암호화 표시는 감싼 전체에 건다. 감싸개가 끼운 리터럴은 포맷 토큰이
     * 아니고, 복호화 목록의 자리는 실제로 나가는 최외곽 SELECT 에서 세야 하며 감싸개가 단 조건도 감싸야 한다 —
     * 다 만든 실행문을 {@link ExecutableSql#wrapped} 로 덧씌우면 목록이 안쪽 SELECT 의 자리를 가리킨 채 나간다.
     */
    public ExecutableSql unshaped(String sql, String before, String after, DbSource connection,
                                  String reason, String operatorUserId) {
        return unshaped(sql, before, after, connection, reason, operatorUserId, null);
    }

    /**
     * 사람이 쓴 물리 문장을 그 문장이 나갈 DB Source 의 statement rule 로 판정한다 — {@link #unshaped} 를 부르기 전에, 쓴 그대로의
     * 문장으로 부른다. 시스템이 조립한 문장(미리보기·프로파일링·실측)은 부르지 않는다: 컬럼 목록을 써 준 사람이 없다.
     *
     * @throws Rejected 규칙을 어긴 문장 — 문장 탓이라 {@link Rejected#blamesTheStatement()} 가 참이다
     */
    public void requireStatementRule(String sql, DbSource connection) {
        requireStatement(sql);
        String violation = StatementRules.check(connection, GoldSqlTemplateResolver.resolveWithTrace(sql).sql());
        if (violation != null) {
            log.info("[statement-rule] 규칙 위반으로 거부 - connectionId: {}", connection.getId());
            throw new Rejected(SqlReadOnlyGuard.Verdict.rejected(violation), violation);
        }
    }

    /**
     * Access Rule 이 규칙 값을 읽어 오는 문장 — {@link #unshaped} 와 같이 포맷 치환·암호화 표시를 건다.
     *
     * @param fillPlaceholders 두 단계를 마친 문장의 {@code {{변수}}} 를 채운다. 채움은 맨 끝이다
     */
    public ExecutableSql unshapedRuleValues(String sql, DbSource connection, String reason, String operatorUserId,
                                            UnaryOperator<String> fillPlaceholders) {
        return unshaped(sql, "", "", connection, reason, operatorUserId, fillPlaceholders);
    }

    private ExecutableSql unshaped(String sql, String before, String after, DbSource connection, String reason,
                                   String operatorUserId, UnaryOperator<String> fillPlaceholders) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException(
                    "권한 셰이핑을 거치지 않는 문장은 그 근거를 함께 낸다.");
        }
        if (operatorUserId == null || operatorUserId.isBlank()) {
            throw new IllegalArgumentException(
                    "실행 주체를 비운 채 고객 DB 로 나가지 않는다 — 이 문장의 담당자를 함께 낸다.");
        }
        requireStatement(sql);
        // 규칙 값 문장의 {{변수}} 는 Access Rule placeholder 라 포맷 토큰으로 읽히면 안 되고 따옴표가 없어 암호화
        // 표시가 파싱하지 못한다 — 따옴표 리터럴로 바꿔 두 단계를 지나고 채우기 직전에 되돌린다.
        PlaceholderSlots slots = fillPlaceholders == null ? null : new PlaceholderSlots();
        String formatted = GoldSqlTemplateResolver.resolveWithTrace(slots == null ? sql : slots.hold(sql)).sql();
        SqlReadOnlyGuard.Verdict verdict = verdictFor(formatted, connection);
        if (!verdict.passed()) {
            throw new Rejected(verdict);
        }
        String logCtx = "physical-unshaped:" + (connection == null ? null : connection.getId());
        AccessShaper held;
        try {
            held = isProxy(connection) ? connectionShaper(connection, operatorUserId, logCtx) : null;
        } catch (ShaperUnavailable e) {
            // 문장 탓이 아니다 — 문장 탓으로 던지면 Universe 가 흔들린 밤 하나에 야간 실측이 그 연결의 safe pool 을 통째로 내린다.
            throw new Rejected(SqlReadOnlyGuard.Verdict.unjudged(AccessShapingService.SHAPING_FAILED_REASON),
                    AccessShapingService.SHAPING_FAILED_REASON);
        }
        EncWrapper.Result enc = markEncryption(before + formatted + after, connection, operatorUserId, held, logCtx);
        if (enc.isRejected()) {
            throw new Rejected(SqlReadOnlyGuard.Verdict.rejected(enc.rejection()), enc.rejection());
        }
        String marked = slots == null ? enc.sql() : fillPlaceholders.apply(slots.release(enc.sql()));
        // 규칙 값 문장은 규칙 본문과 이 요청자의 권한 값을 담는다 — Query Guard 가 다른 요청자에게 보이지 않는다.
        return new ExecutableSql(marked, enc.toRequestParams(), slots == null ? marked : null);
    }

    /**
     * PROXY 연결에서만 감싼다 — 토큰과 복호화 목록을 받아 줄 상대가 게이트웨이뿐이라, JDBC·BigQuery 로
     * 토큰을 보내면 DB 가 문자열 그대로 비교해 예외 없이 0 건이 된다.
     */
    private EncWrapper.Result markEncryption(String sql, DbSource connection, String userId, AccessShaper shaper,
            String logCtx) {
        if (!isProxy(connection) || shaper == null) {
            return EncWrapper.Result.untouched(sql);
        }
        EncWrapper.Result result;
        try {
            // 키는 이 연결의 소스에 선 semantic table 의 것만 — 다른 소스의 같은 물리 이름 semantic table 에 남은 키가 끼지 않게.
            Long binding = accessShaping.getObject().bindingOf(connection, userId);
            result = EncWrapper.wrap(sql, connection.resolveDialect(), shaper.encryptionKeys(binding));
        } catch (RuntimeException e) {
            // 원본 유지로 내려가지 않는다 — 암호화 컬럼이 등록된 배포라면 평문 조건이 그대로 나간다.
            log.warn("암호화 컬럼 처리 실패 - ctx: {}, err: {}", logCtx, e.toString());
            return EncWrapper.Result.rejected(sql, EncWrapper.PROCESSING_FAILED_REASON);
        }
        if (result.isRejected()) {
            // 사유는 로그에 싣지 않는다 — 파싱 실패 사유는 파서가 멈춘 자리의 토큰(조건 값일 수 있다)을 되풀이한다.
            log.info("암호화 컬럼 처리 거부 - ctx: {}", logCtx);
        }
        if (!result.decryptColumns().isEmpty()) {
            log.info("복호화 요청 - ctx: {}, columns: {}", logCtx, result.decryptColumns());
        }
        return result;
    }

    // 셰이퍼를 못 만들면 암호화 컬럼이 있는지조차 모른다 — 있는 쪽으로 보고 거부한다(셰이핑의 fail-closed 와 같다).
    // empty(main 이 없거나 Universe 가 없음)는 셰이퍼 없이 판정한다 — 사람에게 행을 돌려주는 문장이면 main 없는 Universe 는 거부다.
    private AccessShaper connectionShaper(DbSource connection, String userId, String logCtx) {
        try {
            return accessShaping.getObject().shaperForConnection(connection, userId).orElse(null);
        } catch (RuntimeException e) {
            log.warn("셰이퍼 생성 실패 — 거부(fail-closed) - ctx: {}, err: {}", logCtx, e.getMessage());
            throw new ShaperUnavailable();
        }
    }

    private static final class ShaperUnavailable extends RuntimeException {
        ShaperUnavailable() {
            super(null, null, false, false);
        }
    }

    private static boolean isProxy(DbSource connection) {
        return connection != null && connection.isProxy();
    }

    /**
     * 따옴표 없는 {@code {{변수}}} 를 따옴표 리터럴 sentinel 로 바꿔 쥐고 있다가 되돌린다. 따옴표 안의 토큰은 건드리지
     * 않는다 — 포맷 토큰({@code '{{today}}'})이거나 이미 감싼 암호화 토큰이다.
     */
    private static final class PlaceholderSlots {

        private static final Pattern TOKEN = Pattern.compile("\\{\\{\\s*" + RequestAttributes.NAME + "\\s*}}");
        private static final Pattern IN_ENC_TOKEN = Pattern.compile("'\\{\\{enc\\.[^:}']*:(__RLS_PH_\\d+__)}}'");

        private final List<String> tokens = new ArrayList<>();

        String hold(String sql) {
            Matcher matcher = TOKEN.matcher(sql);
            StringBuilder out = new StringBuilder();
            while (matcher.find()) {
                String replacement = matcher.group();
                if (matcher.start() == 0 || sql.charAt(matcher.start() - 1) != '\'') {
                    tokens.add(replacement);
                    replacement = "'__RLS_PH_" + (tokens.size() - 1) + "__'";
                }
                matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
            }
            matcher.appendTail(out);
            return out.toString();
        }

        // placeholder 자리는 감싸지 않는다 — 그 값은 채우는 쪽의 일이라, 암호화 표시가 sentinel 을 감쌌으면 푼다.
        String release(String sql) {
            String out = IN_ENC_TOKEN.matcher(sql).replaceAll("'$1'");
            for (int i = 0; i < tokens.size(); i++) {
                out = out.replace("'__RLS_PH_" + i + "__'", tokens.get(i));
            }
            return out;
        }
    }

    /**
     * 문장이 관문에 막혔다 — <b>판정을 달고</b> 올라간다.
     *
     * <p>사유 문자열만 던지면 호출자가 "이 문장이 쓰기다"와 "분석기가 답을 못 줬다"를 문구로
     * 구분해야 한다. 저장물을 다시 실행하는 경로(야자 야간 실측)는 그 둘에 다른 처분을 해야 하므로
     * — 전자는 풀에서 내리고 후자는 그냥 건너뛴다 — 판정이 예외에 실려 있어야 한다.
     */
    public static final class Rejected extends IllegalArgumentException {

        private final transient SqlReadOnlyGuard.Verdict verdict;

        Rejected(SqlReadOnlyGuard.Verdict verdict) {
            this(verdict, "읽기 전용 SQL 만 실행할 수 있습니다: " + verdict.reason());
        }

        Rejected(SqlReadOnlyGuard.Verdict verdict, String message) {
            super(message);
            this.verdict = verdict;
        }

        /** 문장 자체가 거부됐는가. {@code false} 면 판정을 못 한 것이라 문장 탓이 아니다. */
        public boolean blamesTheStatement() {
            return verdict.analyzable();
        }

        public String rejectReason() {
            return verdict.reason();
        }
    }

    /**
     * 실행문을 만들지 않고 <b>판정만</b> 본다 — 나중에 실행될 문장을 저장 시점에 거르는 자리
     * (야자 safe pool 주입)용.
     *
     * <p>이것은 실행 시점 판정을 대신하지 않는다. 저장물이 실행될 때는 {@link #unshaped} 를 다시
     * 지난다 — 여기서 거르는 이유는 실패를 <b>붙여 넣은 그 자리</b>에서 보여 주기 위해서다.
     */
    public SqlReadOnlyGuard.Verdict verdictFor(String sql, DbSource connection) {
        if (sql == null || sql.isBlank()) {
            return SqlReadOnlyGuard.Verdict.rejected("실행할 SQL 이 비어 있습니다.");
        }
        String dialect = connection == null ? null : connection.resolveDialect();
        return SqlReadOnlyGuard.check(
                dialect == null ? null : sqlServiceFactory.createCompileOnly(dialect), sql);
    }

    /**
     * 쓰기의 후처리를 마친 글 — 물음·울타리 판정·추정·실행이 모두 이 한 글을 본다. {@link #postProcessWrite} 만 만들고, 쓰기의
     * 실행문은 이것에서만 나온다: 문자열에서 바로 나오면 후처리는 그 길이 기억할 때만 걸린다.
     */
    public static final class PostProcessedWrite {

        private final DbSource connection;
        private final String sql;
        private final String nameRefusal;
        private final List<ExecutionRewrite> rewrites;
        private final WriteBreakdown breakdown;

        private PostProcessedWrite(DbSource connection, String sql, String nameRefusal,
                List<ExecutionRewrite> rewrites) {
            this.connection = connection;
            this.sql = sql;
            this.nameRefusal = nameRefusal;
            this.rewrites = List.copyOf(rewrites);
            this.breakdown = WriteBreakdown.extract(sql, connection.resolveDialect());
        }

        public DbSource connection() {
            return connection;
        }

        public String sql() {
            return sql;
        }

        /** 이름 해소가 거절한 까닭(EXPRESSION() 호출, schema 없이 둘 이상에 맞는 테이블 이름) — 없으면 null. 차 있으면 실행문이 없다. */
        public String nameRefusal() {
            return nameRefusal;
        }

        /** 쓴 글이 이 글이 되기까지 바뀐 것 — 포맷 치환, 이름 해소, schema 한정의 순서다. 이름 해소가 거절했으면 그 앞의 것만 있다. */
        public List<ExecutionRewrite> rewrites() {
            return rewrites;
        }

        public WriteBreakdown breakdown() {
            return breakdown;
        }
    }

    /**
     * 쓰기의 후처리 — 포맷 치환, 이름 해소, 그다음 session 기본 schema 가 없는 방언에서 아직 schema 없이 적힌 테이블 이름에 DB
     * Source 의 schema. 암호화 표시·셰이핑은 걸지 않는다: 울타리 친 테이블에 닿는 쓰기는 거절되어 표시할 자리도 셰이핑할 규칙도 없다.
     *
     * @param written 쓴 그대로 — 끝의 문장 종결자는 여기서 뗀다
     * @param target  쓰기가 도는 DB Source
     * @param names   그 DB Source 의 분석기. null 이면 이름을 풀지 않고 적힌 그대로 둔다
     */
    public PostProcessedWrite postProcessWrite(String written, DbSource target, SqlAnalysisService names) {
        requireStatement(written);
        GoldSqlTemplateResolver.Resolved formatted =
                GoldSqlTemplateResolver.resolveWithTrace(SqlText.stripStatementTerminator(written));
        String statement = formatted.sql();
        List<ExecutionRewrite> rewrites = new ArrayList<>(formatted.rewrites());
        String nameRefusal = null;
        if (names != null) {
            try {
                SemanticRewrite.Result resolved = names.resolveWriteNames(statement);
                if (resolved.rejection() != null) {
                    nameRefusal = resolved.rejection().message();
                } else {
                    statement = resolved.sql();
                    for (SemanticRewrite.Applied a : resolved.applied()) {
                        if (a.from() != null && a.to() != null) {
                            rewrites.add(ExecutionRewrite.sl(a.from(), a.to(), a.target()));
                        }
                    }
                }
            } catch (RuntimeException e) {
                // 풀지 못한 semantic 이름은 엔진이 없는 이름으로 거절한다 — 물리 이름만 쓴 문장까지 막지 않는다.
                log.info("쓰기 문장의 이름 해소 실패 — 적힌 그대로 묻는다: {}", e.toString());
            }
        }
        WriteSchemaQualifier.Qualified qualified = withSchema(statement, target);
        rewrites.addAll(qualified.rewrites());
        return new PostProcessedWrite(target, qualified.sql(), nameRefusal, rewrites);
    }

    // 이름 해소는 Semantic Layer 에 있는 테이블만 한정한다 — 없는 이름(새로 만드는 테이블)은 안 붙이면 접속 계정의 schema 에서 돈다.
    private static WriteSchemaQualifier.Qualified withSchema(String statement, DbSource target) {
        if (target.getDbType() == null || !JdbcDialectConfig.qualifiesSchemaInSql(target.getDbType())) {
            return new WriteSchemaQualifier.Qualified(statement, List.of());
        }
        return WriteSchemaQualifier.qualifyWithTrace(statement, target.resolveDialect(), target.getSchemaName());
    }

    /**
     * 사람이 승인한 쓰기의 실행문 — 문장마다 하나, 순서대로다. 읽기 전용 판정을 걸지 않는다 — 그 판정이 쓰기로 읽어 사람에게 물은
     * 문장이다.
     *
     * <p>⛔ 사람의 승인을 거치지 않은 쓰기를 여기 넘기지 말 것 — 판정 없이 고객 DB 에 닿는 길은 이것 하나다.
     *
     * @throws IllegalArgumentException 이름 해소가 거절한 쓰기
     */
    public List<ExecutableSql> approvedWrite(PostProcessedWrite write) {
        if (write.nameRefusal() != null) {
            throw new IllegalArgumentException("이름을 풀지 못한 쓰기는 실행할 수 없습니다: " + write.nameRefusal());
        }
        return write.breakdown().statements().stream().map(s -> new ExecutableSql(s.sql())).toList();
    }

    /** {@link #approvedWrite(PostProcessedWrite)} 이되, 행 규칙 안에 가둔 문장으로 돈다 — {@code held} 는 그 쓰기의 문장마다 하나다. */
    public List<ExecutableSql> approvedWrite(PostProcessedWrite write, List<WriteRowRules.Statement> held) {
        if (approvedWrite(write).size() != held.size()) {
            throw new IllegalArgumentException("가둔 문장의 수가 승인한 쓰기와 다릅니다.");
        }
        return held.stream().map(s -> new ExecutableSql(s.sql(), null, null)).toList();
    }

    /**
     * 쓰기의 실행 계획만 묻는 문장 — 통째로 읽힌 한 문장이고, 계획 요청이 문장을 실행하지 않는 방언일 때만 낸다. 그 밖은 empty: 못 읽은
     * 조각이 든 글이나 여러 문장을 계획 요청에 넣으면 그 조각이 묻기 전에 돌고, Oracle 의 {@code EXPLAIN PLAN} 은 계획표에 쓰고,
     * {@code EXPLAIN ANALYZE} 꼴은 실제로 돈다.
     */
    public Optional<ExecutableSql> writePlan(PostProcessedWrite write) {
        List<WriteBreakdown.Statement> statements = write.breakdown().statements();
        DbSource connection = write.connection();
        if (write.nameRefusal() != null || statements.size() != 1 || statements.get(0).partial()
                || !statements.get(0).rawEntries().isEmpty() || connection.getDbType() == null) {
            return Optional.empty();
        }
        String body = SqlText.stripStatementTerminator(statements.get(0).sql());
        if (body.isBlank()) {
            return Optional.empty();
        }
        return switch (connection.getDbType()) {
            case POSTGRESQL, REDSHIFT -> Optional.of(new ExecutableSql("EXPLAIN (FORMAT JSON) " + body));
            case MYSQL, MARIA -> Optional.of(new ExecutableSql("EXPLAIN " + body));
            default -> Optional.empty();
        };
    }

    private static void requireStatement(String sql) {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("실행할 SQL 이 비어 있습니다.");
        }
    }
}
