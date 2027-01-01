package com.daquv.quvi.service.sql.access;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.nl2sql.AccessApplicability;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.service.sql.SqlServiceFactory;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Access Rule(권한 모양) 셰이핑을 실행 표면 전부가 공유하는 단일 구현.
 *
 * <p>여기 모으기 전에는 표면마다 자기 구현이 있었고 게이트·placeholder 처리·{@code applied_rules}
 * 보존이 서로 달랐다 — 같은 사용자가 같은 SQL 을 다른 화면에서 돌리면 다른 결과가 나올 수 있었다.
 *
 * <p><b>SL version 은 호출자가 정한다.</b> 하나로 수렴시키지 않는 이유: 에이전트는 자기 Workflow 가 도는
 * version(테스트 Branch 일 수 있다)의 규칙으로 셰이핑돼야 하고, 저장물 재실행 표면은 그 사용자 Universe 의
 * main version 규칙이어야 한다. 두 소스는 의도적으로 다르다.
 *
 * <p><b>셰이핑은 실행 직전에만 부른다</b> — 결과를 저장했다가 재사용하면 저작 시점
 * Access Rule 이 저장물에 얼어붙는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccessShapingService {

    /** 사유에 예외 문구를 싣지 않는다 — 셰이퍼 내부 오류가 LLM 컨텍스트와 화면으로 새지 않게. */
    public static final String SHAPING_FAILED_REASON =
            "Access Rule 을 적용하지 못해 쿼리를 실행하지 않았습니다.";

    public static final String NO_ACTIVE_MAIN_REASON =
            "이 연결의 Universe 에 active main Version 이 없어 쿼리를 실행하지 않았습니다.";

    public static final String RELATION_NEEDS_ATTRIBUTES_REASON =
            "이 테이블의 관계형 형태(파라미터 함수) 인자는 요청자의 Request Attribute 로 채우는데, 이 실행에는 Request Attribute 가 "
                    + "없어 실행하지 않았습니다.";

    private final SqlServiceFactory sqlServiceFactory;
    private final SlVersionService slVersionService;
    private final SemanticService semanticService;
    private final ExecutionUniverseResolver universeResolver;
    private final AccessRuleSourceLocator accessRuleSourceLocator;

    /**
     * 실행 대상 Universe 의 main SL version 규칙으로 셰이핑 — 저장된 SQL 을 다시 실행하는
     * 표면(bookmark·보고서·DB 브라우저)용. 그 Universe 에 active main 이 없으면 거부하고, 연결이 어느 Universe 에도
     * 묶이지 않았으면 미적용. 셰이퍼를 만들다 예외가 나면(Universe 모호·dialect 미해석 등) 거부한다.
     */
    public AccessShaping shapeForConnection(String sql, DbSource conn, String userId,
            SqlExecutionOption option, String logCtx) {
        return shapeForConnection(sql, conn, userId, option, logCtx, RequestAttributes.empty());
    }

    /** 이번 요청이 실어 온 속성까지 보는 오버로드 — placeholder 치환과 {@code deny} 판정이 그것으로 돈다. */
    public AccessShaping shapeForConnection(String sql, DbSource conn, String userId,
            SqlExecutionOption option, String logCtx, RequestAttributes attributes) {
        if (conn == null || !AccessApplicability.appliesTo(conn, option)) {
            return AccessShaping.notApplied(sql);
        }
        AccessShaper client;
        try {
            client = shaperForConnection(conn, userId).orElse(null);
        } catch (Exception e) {
            // 셰이퍼를 못 만들면 규칙이 있는지조차 모른다 — 있는 쪽으로 본다(shape 와 같다). empty 만 미적용이다.
            log.warn("RLS client 생성 실패 — 거부(fail-closed) - ctx: {}, connectionId: {}, err: {}",
                    logCtx, conn.getId(), e.getMessage());
            return AccessShaping.rejected(SHAPING_FAILED_REASON);
        }
        if (client == null) {
            return withoutMain(conn, userId, option, logCtx).orElse(AccessShaping.notApplied(sql));
        }
        return shape(sql, client, conn, option, logCtx, attributes, userId);
    }

    /**
     * {@link #shaperForConnection} 이 empty 였던 연결의 판정 — 그 연결이 Universe 에 묶였으면 그 Universe 에 active main 이
     * 없는 것이라 거부를, 어느 Universe 에도 묶이지 않았으면 empty 를 준다.
     */
    public Optional<AccessShaping> withoutMain(DbSource conn, String userId, SqlExecutionOption option,
            String logCtx) {
        if (conn == null || !AccessApplicability.appliesTo(conn, option)) {
            return Optional.empty();
        }
        Long universeId;
        try {
            universeId = universeResolver.resolve(conn.getId(), userId);
        } catch (RuntimeException e) {
            log.warn("Universe 해소 실패 — 거부(fail-closed) - ctx: {}, connectionId: {}, err: {}",
                    logCtx, conn.getId(), e.getMessage());
            return Optional.of(AccessShaping.rejected(SHAPING_FAILED_REASON));
        }
        if (universeId == null) {
            // Semantic Layer 가 없는 배포 — 걸 규칙이 없어 원본으로 간다.
            return Optional.empty();
        }
        // main 이 없는 Universe 는 그 자체로 깨진 배포다 — 미적용으로 넘기면 멀쩡해 보이는 결과 뒤에 숨어 관리자가 모른다.
        // Version 을 풀 때 같은 경우를 거부하는 Semantic SQL 과 같은 판정이다.
        log.warn("active main 없음 — 거부 - ctx: {}, connectionId: {}, universeId: {}",
                logCtx, conn.getId(), universeId);
        return Optional.of(AccessShaping.rejected(NO_ACTIVE_MAIN_REASON));
    }

    /**
     * 이 연결의 Universe main SL version 을 보는 셰이퍼. 그 Universe 에 main version 이 없으면 empty.
     * Access Rule 의 적용 여부({@link AccessApplicability})는 보지 않는다 — 셰이퍼가 주는 것은 규칙만이 아니다
     * (결과 Masking 의 컬럼 사전도 같은 manifest 에서 읽는다).
     */
    public Optional<AccessShaper> shaperForConnection(DbSource conn, String userId) {
        // 진입점이 실행 자원(DbSource)만 든다(저장된 SQL 재실행 표면) — 여기서 한 번 Universe 로 푼다.
        return slVersionService.findMainVersionForUniverse(universeResolver.resolve(conn.getId(), userId))
                .map(version -> sqlServiceFactory.createAccessShaper(
                        version.getVersionId(), userId, conn.resolveDialect(), semanticService));
    }

    /**
     * 호출자가 이미 들고 있는 client 로 셰이핑 — 에이전트는 자기 Workflow 의 SL manifest loader 로
     * 만든 client 를 쓴다.
     *
     * <p>거부(rejected)는 세 가지다: 셰이핑이 mandatory 규칙을 못 넣은 경우, 본문이 <b>열람 권한 밖
     * 컬럼</b>을 짚은 경우({@code deniedColumns} 로 표시 — 원인이 규칙이 아니라 질의다), 그리고
     * <b>JDBC 직결</b> 실행 모드인데 placeholder 가 남은 경우. 후자는 채울 filler 가 없다는 뜻이라 미필터 실행 대신
     * 막는다(fail-closed). PROXY 실행 모드는 게이트웨이가 filler 라서 placeholder 를 SQL string 에
     * 남긴 채 위임한다.
     *
     * <p>원본 SQL 로 degrade 하는 것은 <b>규칙이 없어서 적용할 것이 없는</b> 경우뿐이다 — 셰이퍼 없음 /
     * 게이트 미통과 / 규칙 미참조. 셰이핑 자체가 실패(파싱·오류·예외)했는데 manifest 에 규칙이 있으면
     * 거부한다: 어느 규칙이 걸려야 했는지 모르는 채 원본을 내보내는 것이 곧 권한 없는 실행이다.
     * 규칙이 있는지조차 알 수 없으면(loader 실패) 있는 쪽으로 본다.
     */
    public AccessShaping shape(String sql, AccessShaper client, DbSource conn,
            SqlExecutionOption option, String logCtx) {
        return shape(sql, client, conn, option, logCtx, RequestAttributes.empty());
    }

    /**
     * 이번 요청이 실어 온 속성까지 보는 오버로드.
     *
     * <p><b>치환은 여기 한 자리에서만 한다</b> — 셰이퍼 코어 안에 넣으면 {@code applied_rules} ·
     * 규칙 미리보기 · gold 검증이 전부 값이 든 문자열을 보게 되고, 권한값이 화면과 LLM 컨텍스트로
     * 번진다. 채운 뒤 <b>다시 센</b> 토큰이 filler 게이트의 입력이다.
     */
    public AccessShaping shape(String sql, AccessShaper client, DbSource conn,
            SqlExecutionOption option, String logCtx, RequestAttributes attributes) {
        return shape(sql, client, conn, option, logCtx, attributes, null);
    }

    /**
     * @param userId 이번 요청자. 규칙 조각이 다른 DB Source 를 짚었을 때 그 조회의 실행 주체다 — 비면 그 조회를
     *               못 해 규칙을 못 건 것으로 끝난다
     */
    public AccessShaping shape(String sql, AccessShaper client, DbSource conn,
            SqlExecutionOption option, String logCtx, RequestAttributes attributes, String userId) {
        if (client == null || !AccessApplicability.appliesTo(conn, option)) {
            return AccessShaping.notApplied(sql);
        }
        RequestAttributes attrs = attributes != null ? attributes : RequestAttributes.empty();
        // null = 아직 모른다. catch 에서 이 값이 null 이면 규칙 유무를 판정하다 죽은 것이라 있는 쪽으로 본다.
        Boolean hasRules = null;
        try {
            hasRules = client.hasAccessRules();
            ShapeResult result = client.applyAccessRules(sql, attrs, fragmentsFor(client, conn, userId));
            if (result == null || !result.isSuccess()) {
                if (hasRules) {
                    log.warn("권한 셰이핑 실패 — 거부(fail-closed) - ctx: {}, err: {}",
                            logCtx, result == null ? null : result.getError());
                    return AccessShaping.rejected(SHAPING_FAILED_REASON);
                }
                return AccessShaping.notApplied(sql);
            }
            if (result.isRejected()) {
                if (result.isTableDenied()) {
                    // 사유에도 로그에도 테이블 이름을 싣지 않는다 — 어느 것이 막혔는지는
                    // AccessShaper 가 자기 로그에 한 번 남기고 끝이다.
                    log.info("권한 셰이핑 테이블 거부 - ctx: {}", logCtx);
                    return AccessShaping.tableDenied(result.getReason());
                }
                // 사유는 로그에 싣지 않는다 — 파싱 실패 사유는 파서가 멈춘 자리의 토큰(조건 값일 수 있다)을 되풀이한다.
                log.info("RLS 거부 - ctx: {}, deniedColumns: {}", logCtx, result.getDeniedColumns());
                return result.getDeniedColumns().isEmpty()
                        ? AccessShaping.rejected(result.getReason())
                        : AccessShaping.columnDenied(result.getReason(), result.getDeniedColumns());
            }
            String shaped = result.getShapedSql();
            if (!result.isApplied() || shaped == null || shaped.isBlank()) {
                return AccessShaping.notApplied(sql);
            }
            List<String> placeholders = result.getPlaceholders();
            if (placeholders != null && !placeholders.isEmpty() && !attrs.isEmpty()) {
                // 열 권한 자리는 셰이퍼가 식별자로 이미 채웠다 — 남았다면 거절한 것이라 값으로 다시 채우지 않고
                // filler 게이트로 보낸다. 같은 토큰을 행 권한이 함께 쓰면 그 자리도 남는데, 막는 쪽으로 기운다.
                PlaceholderFiller.Filled filled =
                        PlaceholderFiller.fill(shaped, attrs, result.getColumnPlaceholders(),
                                result.getPlaceholderSlots(), Dialect.of(client.dialect()));
                shaped = filled.sql();
                placeholders = filled.remaining();
                if (!filled.filled().isEmpty()) {
                    log.info("권한 placeholder 치환 - ctx: {}, filled: {}, remaining: {}",
                            logCtx, filled.filled(), placeholders);
                }
            }
            boolean hasPlaceholders = placeholders != null && !placeholders.isEmpty();
            // filler 게이트: 채울 주체가 없을 때만 막는다. quvi-data 자신이 바로 위에서 먼저 채웠고,
            // 남은 것은 NO_EXECUTION 이면 hand-off 받은 호출자가, PROXY 실행 모드면 위임받은
            // 게이트웨이가 채운다 — JDBC 직결 실행 모드만 채울 상대가 없다.
            if (hasPlaceholders && !conn.isProxy() && option != SqlExecutionOption.NO_EXECUTION) {
                log.warn("RLS placeholder 실행 차단(fail-closed) - ctx: {}, option: {}, placeholders: {}",
                        logCtx, option, placeholders);
                return AccessShaping.rejected(
                        "Access Rule 의 placeholder 값을 채울 수 없어 쿼리를 실행하지 않았습니다. "
                                + "요청이 그 이름의 Request Attribute 를 싣지 않았거나 열 권한 자리에 Semantic Table 의 컬럼이 아닌 "
                                + "이름이 왔고, JDBC 연결 실행 모드에는 대신 채울 주체가 없습니다.");
            }
            log.info("RLS 적용 - ctx: {}, custom: {}, placeholders: {}, distortion: {}",
                    logCtx, conn.isProxy(), placeholders, result.getDistortionContexts());
            return AccessShaping.shaped(shaped, result.getAppliedRules(), result.getKnownColumnLists(), placeholders,
                    result.getDistortionContexts());
        } catch (Exception e) {
            if (hasRules == null || hasRules) {
                log.warn("권한 셰이핑 예외 — 거부(fail-closed) - ctx: {}, err: {}", logCtx, e.getMessage());
                return AccessShaping.rejected(SHAPING_FAILED_REASON);
            }
            log.warn("권한 셰이핑 예외 (규칙 없음, 원본 SQL 유지) - ctx: {}, err: {}", logCtx, e.getMessage());
            return AccessShaping.notApplied(sql);
        }
    }

    /**
     * 셰이핑을 건너뛰는 문장에 관계형 형태만 넣는다 — 인자는 권한이 아니라 물리 주소라, 빠지면 문장이 성립하지 않는다.
     *
     * <p>이 문장에는 묻는 사람이 없어 Request Attribute 로 채우지 않는다. 지금 요청의 속성은 문장이 나가는 Operator 의 것이
     * 아닐 수 있다. 남은 placeholder 는 {@link #shape} 와 같은 filler 게이트를 지난다.
     *
     * @param versionId      관계형 형태를 읽을 Semantic Layer version
     * @param targetSourceId 문장이 나갈 DB Source 의 binding
     */
    public AccessShaping relationForm(String sql, DbSource conn, Long versionId, String operatorUserId,
            Long targetSourceId) {
        ShapeResult result = sqlServiceFactory
                .createAccessShaper(versionId, operatorUserId, conn.resolveDialect(), semanticService)
                .applyRelationForm(sql, targetSourceId);
        if (!result.isSuccess()) {
            return AccessShaping.rejected(SHAPING_FAILED_REASON);
        }
        if (result.isRejected()) {
            return AccessShaping.rejected(result.getReason());
        }
        if (!result.isApplied()) {
            return AccessShaping.notApplied(sql);
        }
        if (!result.getPlaceholders().isEmpty() && !conn.isProxy()) {
            return AccessShaping.rejected(RELATION_NEEDS_ATTRIBUTES_REASON);
        }
        return AccessShaping.shaped(result.getShapedSql(), result.getAppliedRules(), result.getKnownColumnLists(),
                result.getPlaceholders(), result.getDistortionContexts());
    }

    /**
     * 셰이핑을 끝내지 못한 문장(상한 초과·중단)의 판정 — {@link #shape} 가 예외로 끝났을 때와 같다: 규칙이 있거나
     * 있는지 모르면 거부, 없을 때만 원본.
     */
    public AccessShaping abandoned(String sql, AccessShaper client, DbSource conn, SqlExecutionOption option) {
        if (client == null || !AccessApplicability.appliesTo(conn, option)) {
            return AccessShaping.notApplied(sql);
        }
        try {
            if (!client.hasAccessRules()) {
                return AccessShaping.notApplied(sql);
            }
        } catch (Exception e) {
            // 규칙 유무를 모르면 있는 쪽으로 본다.
        }
        return AccessShaping.rejected(SHAPING_FAILED_REASON);
    }

    /**
     * 셰이핑 앞에서 다른 판정이 문장을 거부할 때 그 거부보다 먼저 묻는 테이블 거부 — 닫힌 semantic table 을 읽는 문장이면
     * {@link #shape} 가 냈을 테이블 거부를, 아니면 empty 다. 판정 재료는 {@link #shape} 와 같다.
     */
    public Optional<AccessShaping> tableDenial(String sql, AccessShaper client, DbSource conn,
            SqlExecutionOption option, String logCtx, RequestAttributes attributes, String userId) {
        if (client == null || !AccessApplicability.appliesTo(conn, option)) {
            return Optional.empty();
        }
        try {
            if (!client.deniesTable(sql, attributes != null ? attributes : RequestAttributes.empty(),
                    bindingOf(conn, userId, client))) {
                return Optional.empty();
            }
        } catch (RuntimeException e) {
            log.warn("테이블 거부 판정 실패 - ctx: {}, err: {}", logCtx, e.getMessage());
            return Optional.empty();
        }
        log.info("권한 셰이핑 테이블 거부 - ctx: {}", logCtx);
        return Optional.of(AccessShaping.tableDenied(ShapeResult.TABLE_DENIED_REASON));
    }

    /**
     * 이미 풀린 semantic table 들 중 이번 요청자에게 닫힌 것이 있는가 — 문장이 갈 DB Source 를 정하지 못해
     * {@link #tableDenial} 이 실행 소스를 기준으로 판정할 수 없는 자리의 테이블 거부다. semantic table 이름은 version 안에서
     * 유일해, 이름이 곧 제 DB Source 의 규칙을 가리킨다.
     */
    public boolean deniesAnyOf(Collection<String> semanticTableNames, AccessShaper client, DbSource conn,
            SqlExecutionOption option, String logCtx, RequestAttributes attributes) {
        if (client == null || !AccessApplicability.appliesTo(conn, option)) {
            return false;
        }
        try {
            if (!client.deniesAnyOf(semanticTableNames, attributes)) {
                return false;
            }
        } catch (RuntimeException e) {
            log.warn("테이블 거부 판정 실패 - ctx: {}, err: {}", logCtx, e.getMessage());
            return false;
        }
        log.info("권한 셰이핑 테이블 거부 - ctx: {}", logCtx);
        return true;
    }

    /** 셰이퍼를 만들지 못한 문장의 판정 — 규칙이 있는지 알 수 없으니 있는 쪽으로 본다. */
    public AccessShaping shaperUnavailable(String sql, DbSource conn, SqlExecutionOption option) {
        if (!AccessApplicability.appliesTo(conn, option)) {
            return AccessShaping.notApplied(sql);
        }
        return AccessShaping.rejected(SHAPING_FAILED_REASON);
    }

    /**
     * 이 연결을 이 사용자의 Universe 가 묶은 binding — 같은 이름의 테이블이 여러 소스에 있을 때 어느 semantic table 의 것인지
     * 가르는 근거다. 못 정하면 {@code null}.
     */
    public Long bindingOf(DbSource conn, String userId) {
        return conn == null || conn.getId() == null ? null : universeResolver.bindingOf(conn.getId(), userId);
    }

    // 셰이퍼가 읽는 Version 의 Universe 에서 짚는다 — manifest 의 semantic table 은 그 Universe 의 binding 을 든다.
    private Long bindingOf(DbSource conn, String userId, AccessShaper client) {
        return conn == null || conn.getId() == null ? null
                : universeResolver.bindingOf(conn.getId(), userId, client.ruleVersionId());
    }

    /**
     * 규칙 조각을 꽂기 전 후처리의 재료 — 이 문장이 실제로 갈 연결이 기준이다. 암호화 표시는 본문과 같이
     * PROXY 연결에서만 건다.
     *
     * <p>version 은 조각이 테이블을 짚었을 때 처음 푼다 — 대부분의 규칙은 subquery 가 없어 저장소를 볼 일이 없다.
     */
    private AccessShaper.Fragments fragmentsFor(AccessShaper client, DbSource conn, String userId) {
        // 같은 이름의 테이블이 여러 소스에 있을 때 어느 semantic table 의 규칙을 걸지 가르는 근거 — 이 연결이 Universe 에서 든 binding.
        Long targetBinding = bindingOf(conn, userId, client);
        Supplier<Long> versionId = () -> {
            Long pinned = client.ruleVersionId();
            if (pinned != null || conn.getId() == null) {
                return pinned;
            }
            return slVersionService.findMainVersionForUniverse(universeResolver.resolve(conn.getId(), userId))
                    .map(LayerVersion::getVersionId).orElse(null);
        };
        return new AccessShaper.Fragments(accessRuleSourceLocator.forTarget(conn, versionId, userId),
                conn.isProxy(), targetBinding);
    }
}
