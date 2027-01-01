package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.SqlTableResolver;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Access Rule 조각의 subquery 는 실행 대상과 다른 DB Source 의 model <b>만</b> 짚었을 때만 그
 * 소스에서 읽고, 소속을 모르는 테이블은 실행 대상의 것으로 본다. 한 subquery 가 두 소스에 걸치면 거부한다.
 * 다른 소스의 조회도 실행 대상과 같은 filler 게이트를 지난다 — 채우지 못한 placeholder 는 PROXY 가 아니면 보내지 않는다.
 * 그 조회도 값을 읽는 소스의 Query Guard 판정을 받고, 막히면 규칙 없이 실행하지 않고 셰이핑을 거부한다.
 * 소스가 앞 행만 돌려주었다고 밝히면 그 행으로 규칙 값을 만들지 않고 셰이핑을 거부한다.
 * 옮겨 적는 값은 소스에서 맞던 행을 그대로 맞혀야 한다 — CHAR(n) 의 칸 채우기(뒤 공백)는 값이 아니라 뗀다.
 *
 * Rule: PX-C14, YJ-Q029, AS-I18
 */
@DisplayName("Access Rule 조각의 DB Source 판정")
class AccessRuleSourceLocatorTest {

    private static final long VERSION = 7L;

    private final SqlTableResolver resolver = mock(SqlTableResolver.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final PhysicalSqlGateway physical = mock(PhysicalSqlGateway.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final AccessRuleSourceLocator locator = new AccessRuleSourceLocator(
            provider(resolver), provider(universes), provider(physical), provider(executor), BeanProviders.absent());

    private final DbSource target = connection(1L, ConnectionType.JDBC);
    private final DbSource other = connection(2L, ConnectionType.JDBC);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(bean);
        return provider;
    }

    private static DbSource connection(long id, ConnectionType type) {
        return DbSource.builder().id(id).dbType(DbType.ORACLE).connectionType(type).build();
    }

    private void models(Map<String, Long> tableToBinding, Set<String> unresolved) {
        List<SemanticTable> models = tableToBinding.entrySet().stream()
                .map(e -> SemanticTable.builder().versionId(VERSION).name(e.getKey())
                        .universeSourceId(e.getValue()).build())
                .toList();
        when(resolver.resolveTables(eq(VERSION), anySet()))
                .thenReturn(new SqlTableResolver.TableResult(models, unresolved));
        when(universes.dbConnectionForBinding(10L)).thenReturn(Optional.of(target));
        when(universes.dbConnectionForBinding(20L)).thenReturn(Optional.of(other));
    }

    private AccessRuleSources sources() {
        return locator.forTarget(target, () -> VERSION, "u1");
    }

    @Test
    @DisplayName("실행 대상과 같은 소스의 model 이면 그대로 둔다")
    void sameSourceStays() {
        models(Map.of("perm", 10L), Set.of());

        assertThat(sources().locate(Set.of("perm"))).isNull();
    }

    @Test
    @DisplayName("Semantic Layer 에 없는 테이블만 짚었으면 실행 대상의 것으로 본다")
    void unknownTablesStayWithTheTarget() {
        models(Map.of(), Set.of("systabauth"));

        assertThat(sources().locate(Set.of("systabauth"))).isNull();
    }

    @Test
    @DisplayName("다른 소스의 model 만 짚었으면 그 소스다 — 그 소스의 방언으로 찍는다")
    void otherSourceIsLocated() {
        models(Map.of("perm", 20L), Set.of());

        AccessRuleSources.Foreign foreign = sources().locate(Set.of("perm"));

        assertThat(foreign).isNotNull();
        assertThat(foreign.dialect()).isEqualTo("oracle");
    }

    @Test
    @DisplayName("한 subquery 가 두 소스에 걸치거나, 다른 소스의 model 과 모르는 테이블이 섞이면 거부한다")
    void mixedSourcesAreRefused() {
        models(Map.of("perm", 20L, "emp", 10L), Set.of());
        assertThatThrownBy(() -> sources().locate(Set.of("perm", "emp")))
                .isInstanceOf(AccessRuleSources.Refused.class);

        models(Map.of("perm", 20L), Set.of("systabauth"));
        assertThatThrownBy(() -> sources().locate(Set.of("perm", "systabauth")))
                .isInstanceOf(AccessRuleSources.Refused.class);
    }

    @Test
    @DisplayName("version 을 모르면 판정할 재료가 없어 실행 대상의 것으로 본다")
    void unknownVersionStays() {
        assertThat(locator.forTarget(target, () -> null, "u1").locate(Set.of("perm"))).isNull();
        verifyNoInteractions(resolver);
    }

    @Test
    @DisplayName("채우지 못한 placeholder 는 JDBC 연결로 보내지 않는다")
    void unfilledPlaceholderIsNotSentOverJdbc() {
        models(Map.of("perm", 20L), Set.of());
        AccessRuleSources.Foreign foreign = sources().locate(Set.of("perm"));

        assertThatThrownBy(() -> foreign.fetch("SELECT 1 FROM ACL_TBL WHERE GRANTEE_ID = {{user}}",
                RequestAttributes.empty(), 1))
                .isInstanceOf(AccessRuleSources.Refused.class);
        verifyNoInteractions(executor);
    }

    @Test
    @DisplayName("등록 검증은 판정만 하고 다른 소스에서 돌리지 않는다")
    void dryRunDoesNotExecute() {
        models(Map.of("perm", 20L), Set.of());

        AccessRuleSources.Foreign foreign = locator.dryRun(target, VERSION).locate(Set.of("perm"));

        assertThat(foreign.fetch("SELECT 1 FROM ACL_TBL", RequestAttributes.empty(), 1)).isEmpty();
        verifyNoInteractions(physical, executor);
    }

    @Test
    @DisplayName("다른 소스의 조회는 Access Rule 을 다시 걸지 않는 문장으로, 요청자의 신원으로 나간다")
    void fetchRunsUnshapedAsTheRequester() {
        models(Map.of("perm", 20L), Set.of());
        when(physical.unshapedRuleValues(any(), eq(other), any(), eq("u1"), any())).thenReturn(ExecutableSqlFixtures.of("SELECT 1"));
        AccessRuleSources.Foreign foreign = sources().locate(Set.of("perm"));

        foreign.fetch("SELECT 1 FROM ACL_TBL", RequestAttributes.empty(), 5);

        verify(executor).streamBounded(any(), eq(other), any(), any(), eq("u1"), any(), any());
    }

    @Test
    @DisplayName("소스가 상한 전에 끊었다고 밝히면 받은 앞 행을 규칙 값으로 돌려주지 않고 거부한다")
    void aSourceCutBelowTheCapRefusesTheShaping() {
        models(Map.of("perm", 20L), Set.of());
        when(physical.unshapedRuleValues(any(), eq(other), any(), eq("u1"), any()))
                .thenReturn(ExecutableSqlFixtures.of("SELECT DEPT FROM ACL_TBL"));
        streamed(List.of(new Object[]{"D1"}, new Object[]{"D2"}), true);
        AccessRuleSources.Foreign foreign = sources().locate(Set.of("perm"));

        assertThatThrownBy(() -> foreign.fetch("SELECT DEPT FROM ACL_TBL", RequestAttributes.empty(), 5))
                .isInstanceOf(AccessRuleSources.Refused.class);
    }

    @Test
    @DisplayName("상한까지 받아 끊긴 결과는 그대로 돌려준다 — 상한 초과는 호출자가 센다")
    void aCutAtTheCapIsLeftToTheCaller() {
        models(Map.of("perm", 20L), Set.of());
        when(physical.unshapedRuleValues(any(), eq(other), any(), eq("u1"), any()))
                .thenReturn(ExecutableSqlFixtures.of("SELECT DEPT FROM ACL_TBL"));
        streamed(List.of(new Object[]{"D1"}, new Object[]{"D2"}), true);
        AccessRuleSources.Foreign foreign = sources().locate(Set.of("perm"));

        assertThat(foreign.fetch("SELECT DEPT FROM ACL_TBL", RequestAttributes.empty(), 2)).hasSize(2);
    }

    @Test
    @DisplayName("CHAR 열의 뒤 공백은 칸 채우기라 떼고 돌려준다 — 앞 공백과 VARCHAR 의 뒤 공백은 값이라 그대로")
    void charPaddingIsNotTranscribed() {
        models(Map.of("perm", 20L), Set.of());
        when(physical.unshapedRuleValues(any(), eq(other), any(), eq("u1"), any()))
                .thenReturn(ExecutableSqlFixtures.of("SELECT DEPT_CD, LEAD_CD, MEMO FROM ACL_TBL"));
        streamed(List.of(new ColumnHeader("DEPT_CD", ColumnType.CHAR), new ColumnHeader("LEAD_CD", ColumnType.CHAR),
                        new ColumnHeader("MEMO", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"D01       ", "  D02     ", "D03  "}), false);
        AccessRuleSources.Foreign foreign = sources().locate(Set.of("perm"));

        List<Object[]> rows = foreign.fetch("SELECT DEPT_CD, LEAD_CD, MEMO FROM ACL_TBL", RequestAttributes.empty(), 5);

        assertThat(rows).singleElement().satisfies(row ->
                assertThat(row).containsExactly("D01", "  D02", "D03  "));
    }

    private void streamed(List<Object[]> rows, boolean cut) {
        streamed(List.of(), rows, cut);
    }

    private void streamed(List<ColumnHeader> header, List<Object[]> rows, boolean cut) {
        doAnswer(invocation -> {
            SqlExecutor.RowBatchHandler handler = invocation.getArgument(5);
            handler.onHeader(header);
            handler.onBatch(rows);
            return cut;
        }).when(executor).streamBounded(any(), eq(other), any(), any(), eq("u1"), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("Query Guard 가 값을 읽을 소스에서 막으면 규칙을 걸 수 없다는 거부다 — 그 소스로 나가지 않는다")
    void aBlockedRuleValueReadRefusesTheShaping() {
        QueryGuardGateService gate = mock(QueryGuardGateService.class);
        when(gate.evaluate(eq("SELECT 1"), eq(other), eq("u1"), any()))
                .thenReturn(QueryGuardGateService.QueryGuardGateDecision.blocked("heavy", other.getId()));
        ObjectProvider<QueryGuardGateService> gates = mock(ObjectProvider.class);
        when(gates.getIfAvailable()).thenReturn(gate);
        AccessRuleSourceLocator guarded = new AccessRuleSourceLocator(provider(resolver), provider(universes),
                provider(physical), provider(executor), gates);
        models(Map.of("perm", 20L), Set.of());
        when(physical.unshapedRuleValues(any(), eq(other), any(), eq("u1"), any()))
                .thenReturn(ExecutableSqlFixtures.of("SELECT 1"));
        AccessRuleSources.Foreign foreign = guarded.forTarget(target, () -> VERSION, "u1").locate(Set.of("perm"));

        assertThatThrownBy(() -> foreign.fetch("SELECT 1 FROM ACL_TBL", RequestAttributes.empty(), 5))
                .isInstanceOf(AccessRuleSources.Refused.class);
        verifyNoInteractions(executor);
    }
}
