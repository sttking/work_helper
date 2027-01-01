package com.daquv.quvi.service.sql;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.util.PromptDates;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.universe.UniverseService;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * 테스트가 {@link ExecutableSql} 을 만들고 관문을 흉내내는 유일한 자리.
 *
 * <p>생성자가 package-private 인 것이 프로덕션의 잠금이고, 테스트는 같은 패키지에 서서 그 잠금을
 * 건드리지 않은 채 값을 만든다. <b>이 클래스는 테스트 소스에만 있다</b> — 프로덕션 코드가 여기에
 * 닿을 수 없으므로, 게이트웨이 밖에서 실행문이 만들어지는 길은 여전히 없다.
 */
public final class ExecutableSqlFixtures {

    private static final Long MAIN_VERSION_ID = 1L;

    private ExecutableSqlFixtures() {
    }

    public static ExecutableSql of(String sql) {
        return new ExecutableSql(sql);
    }

    public static ExecutableSql of(String sql, Map<String, Object> proxyParams) {
        return new ExecutableSql(sql, proxyParams);
    }

    /** 사람·에이전트가 쓴 문장 — 관문({@link SemanticSqlGateway})이 낸 것처럼. DB Source 의 결과 행 상한이 이 문장에 걸린다. */
    public static ExecutableSql authored(String sql) {
        return ExecutableSql.authored(sql, null, sql);
    }

    /** {@link #executable(String)} 의 사람·에이전트가 쓴 문장판. */
    public static SemanticSqlGateway.Executable authoredExecutable(String sql) {
        return new SemanticSqlGateway.Executable(authored(sql), null, false, null, List.of(), false,
                false, List.of(), List.of(), List.of(), Set.of(), sql, List.of(), null, List.of());
    }

    /** 아무것도 바꾸지 않은 앞 셋의 결과. */
    public static SemanticSqlGateway.Rewritten rewritten(String sql, String... tableReferences) {
        return new SemanticSqlGateway.Rewritten(sql, null, List.of(), List.of(),
                Map.of(), Map.of(), Set.of(tableReferences), null, null, null);
    }

    /** 아무것도 바꾸지 않은 실행문. */
    public static SemanticSqlGateway.Executable executable(String sql) {
        return executable(sql, false, List.of());
    }

    public static SemanticSqlGateway.Executable executable(String sql, boolean accessApplied,
            List<AccessShaper.AppliedRule> rules) {
        return executable(sql, accessApplied, rules, List.of());
    }

    /** {@code knownColumnLists} 에 없는 열 규칙은 보이는 목록을 quvi-data 가 모르는 것이다. */
    public static SemanticSqlGateway.Executable executable(String sql, boolean accessApplied,
            List<AccessShaper.AppliedRule> rules, List<AccessShaper.KnownColumnList> knownColumnLists) {
        List<ExecutionRewrite> rewrites = rules.stream()
                .filter(r -> r.expression() != null && !r.expression().isBlank())
                .map(r -> ExecutionRewrite.accessRule(r.expression(), r.table()))
                .toList();
        return new SemanticSqlGateway.Executable(of(sql), null, false, null, List.of(), false,
                accessApplied, rewrites, rules, List.of(), Set.of(), sql, List.of(), null, knownColumnLists);
    }

    /**
     * 협력자 없이 세운 진짜 관문 — 호출자가 든 분석기·셰이퍼로만 후처리가 걸린다. versionId 없이 연결만 든
     * 요청은 고정된 main 으로 풀리고, 소스 판정은 기본 좌표로 떨어진다.
     */
    public static SemanticSqlGateway gateway() {
        return gateway(defaultSourceRouter());
    }

    /** {@link #gateway} 와 같되 포맷 치환이 이 clock 의 "오늘"로 걸린다. */
    public static SemanticSqlGateway gatewayAt(Clock clock) {
        return gateway(defaultSourceRouter(), null, mock(SqlServiceFactory.class), clock);
    }

    /** 요청에 Version 이 실린 경우(역매핑이 도는 경로)에도 통과하는 관문 — 소스 판정은 기본 좌표로 떨어진다. */
    public static SemanticSqlGateway gatewayOnVersion() {
        return gateway(defaultSourceRouter());
    }

    private static SqlSourceRouter defaultSourceRouter() {
        SqlSourceRouter router = mock(SqlSourceRouter.class);
        lenient().when(router.route(any(), any(), any())).thenReturn(new SqlSourceRouter.Route(null, List.of(), null));
        return router;
    }

    /**
     * Version 이 semantic schema 밖 참조를 허용으로 둔 관문 — 판정이 아니라 그 뒤(실행 오류 번역 등)가 관심사인 테스트용. 다른
     * 관문은 Version 설정을 읽지 못해 제품 기본값(거부)으로 판정한다.
     */
    public static SemanticSqlGateway gatewayAllowingOutsideSemanticSchema() {
        VersionSettingService settings = mock(VersionSettingService.class);
        lenient().when(settings.rejectsOutsideSemanticSchema(any())).thenReturn(false);
        return gateway(defaultSourceRouter(), settings);
    }

    /** 소스 판정이 모든 문장을 이 사유로 거부하는 관문 — 거부 문구가 싣는 이름을 보려는 테스트용. */
    public static SemanticSqlGateway gatewayRejectingSourceRoute(String reason, String... semanticTableNames) {
        SqlSourceRouter router = mock(SqlSourceRouter.class);
        lenient().when(router.route(any(), any(), any()))
                .thenReturn(new SqlSourceRouter.Route(null, List.of(semanticTableNames), reason));
        VersionSettingService settings = mock(VersionSettingService.class);
        lenient().when(settings.rejectsOutsideSemanticSchema(any())).thenReturn(false);
        return gateway(router, settings);
    }

    /** 호출자의 연결을 Universe 가 이 binding 으로 묶은 관문 — 소스 판정은 기본 좌표로 떨어져 그 binding 이 실행 소스다. */
    public static SemanticSqlGateway gatewayBoundTo(Long binding) {
        ExecutionUniverseResolver resolver = mock(ExecutionUniverseResolver.class);
        lenient().when(resolver.bindingOf(any(), any())).thenReturn(binding);
        lenient().when(resolver.bindingOf(any(), any(), any())).thenReturn(binding);
        return gateway(defaultSourceRouter(), null, mock(SqlServiceFactory.class),
                Clock.system(PromptDates.zone()), resolver);
    }

    /** 분석기·셰이퍼를 이 factory 에서 만드는 관문 — 만들기가 실패하는 경로를 보려는 테스트용. */
    public static SemanticSqlGateway gatewayWith(SqlServiceFactory factory) {
        return gateway(defaultSourceRouter(), null, factory);
    }

    private static SemanticSqlGateway gateway(SqlSourceRouter router) {
        return gateway(router, null);
    }

    private static SemanticSqlGateway gateway(SqlSourceRouter router,
            VersionSettingService settings) {
        return gateway(router, settings, mock(SqlServiceFactory.class));
    }

    private static SemanticSqlGateway gateway(SqlSourceRouter router,
            VersionSettingService settings, SqlServiceFactory factory) {
        return gateway(router, settings, factory, Clock.system(PromptDates.zone()));
    }

    private static SemanticSqlGateway gateway(SqlSourceRouter router,
            VersionSettingService settings, SqlServiceFactory factory, Clock clock) {
        return gateway(router, settings, factory, clock, mock(ExecutionUniverseResolver.class));
    }

    private static SemanticSqlGateway gateway(SqlSourceRouter router,
            VersionSettingService settings, SqlServiceFactory factory, Clock clock,
            ExecutionUniverseResolver resolver) {
        LayerVersion main = mock(LayerVersion.class);
        lenient().when(main.getVersionId()).thenReturn(MAIN_VERSION_ID);
        SlVersionService versions = mock(SlVersionService.class);
        lenient().when(versions.findMainVersionForUniverse(any())).thenReturn(Optional.of(main));
        return new SemanticSqlGateway(factory, versions, null,
                resolver, router,
                new StatementTargetResolver(mock(UniverseService.class), null, null),
                AccessShapingFixtures.sameSource(), settings, clock);
    }

    /**
     * 후처리를 전혀 걸지 않고 원문을 그대로 통과시키는 관문 — 후처리 자체가 관심사가 아닌 테스트용.
     * 후처리의 내용이 관심사인 테스트는 이것 대신 자기 응답을 stub 한다.
     */
    public static SemanticSqlGateway passthroughGateway(String... tableReferences) {
        SemanticSqlGateway gateway = mock(SemanticSqlGateway.class);
        lenient().when(gateway.rewrite(any())).thenAnswer(inv ->
                rewritten(((SemanticSqlRequest) inv.getArgument(0)).sql(), tableReferences));
        lenient().when(gateway.toExecutable(any(), any())).thenAnswer(inv ->
                executable(((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql()));
        lenient().when(gateway.prepare(any())).thenAnswer(inv ->
                executable(((SemanticSqlRequest) inv.getArgument(0)).sql()));
        return gateway;
    }
}
