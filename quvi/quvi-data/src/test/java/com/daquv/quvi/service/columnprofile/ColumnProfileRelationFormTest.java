package com.daquv.quvi.service.columnprofile;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingFixtures;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 파라미터 함수로만 닿는 semantic table 의 Column Profile 은 그 인자를 붙인 문장으로 모으고, 행·열 권한과
 * 테이블 거부는 그 문장에 들어가지 않는다. 인자가 Request Attribute 를 요구하는데 채울 쪽이 없으면 문장을 보내지 않고 그 까닭을
 * 수집 메시지에 남긴다.
 *
 * Rule: AS-I8, CP-I3
 */
class ColumnProfileRelationFormTest {

    private static final Long RULE_ID = 41L;
    private static final Long PROFILE_ID = 9L;
    private static final Long VERSION_ID = 2L;
    private static final String OPERATOR = "operator1";
    private static final Location LOCATION = new Location(7L, null, "sales", "orders", "status");

    private final ColumnProfileTargets targets = mock(ColumnProfileTargets.class);
    private final ColumnProfileStore store = mock(ColumnProfileStore.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final SqlServiceFactory factory = mock(SqlServiceFactory.class);
    private final SemanticLayerLoader loader = mock(SemanticLayerLoader.class);

    private ColumnProfileCollectionService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void wire() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        when(factory.createCompileOnly(anyString())).thenReturn(analysis);
        when(factory.createAccessShaper(eq(VERSION_ID), eq(OPERATOR), anyString(), any()))
                .thenReturn(new AccessShaper(loader, "postgres"));
        AccessShapingService shaping = spy(AccessShapingFixtures.sameSource(factory, null, null,
                mock(ExecutionUniverseResolver.class)));
        doReturn(Optional.empty()).when(shaping).shaperForConnection(any(), any());
        ObjectProvider<AccessShapingService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(shaping);

        service = new ColumnProfileCollectionService(targets, store, mock(DesignatedOperator.class),
                new PhysicalSqlGateway(factory, provider), executor, universeService, null, null,
                mock(InformationSchemaService.class));
        DecodingRule rule = DecodingRule.builder()
                .id(RULE_ID).universeId(1L).versionId(VERSION_ID)
                .kind(DecodingRuleKind.VALUE_PENALTY).site(DecodingSite.VALUE)
                .targetSourceId(LOCATION.universeSourceId()).targetSchemaName(LOCATION.schemaName())
                .targetTableName(LOCATION.tableName()).targetColumnName(LOCATION.columnName())
                .targetKey(LOCATION.digest()).enabled(true)
                .build();
        when(targets.forRule(RULE_ID)).thenReturn(new ColumnProfileTargets.Target(rule, LOCATION, OPERATOR));
        ColumnProfile profile = ColumnProfile.builder().id(PROFILE_ID).build();
        when(store.ensure(1L, LOCATION, OPERATOR)).thenReturn(profile);
        when(store.recordSuccess(eq(PROFILE_ID), any())).thenReturn(profile);
        when(store.recordFailure(eq(PROFILE_ID), anyString())).thenReturn(profile);
        when(executor.execute(any(), any(), anyString(), eq(OPERATOR), any()))
                .thenReturn(new SqlResult(List.of(), List.<Object[]>of(new Object[]{5L, 4L})));
    }

    @Test
    void bothStatementsCarryTheArgumentsAndNoPermission() {
        connect(ConnectionType.JDBC);
        manifest(7L, rule("relation", "'2026', 'KR'"), rule("where", "status = 'OPEN'"),
                rule("column", "status"), rule("deny", "{{dept}} = 'A'"));

        service.collect(RULE_ID);

        verify(store).recordSuccess(eq(PROFILE_ID), any());
        assertThat(countsSent()).isEqualTo(
                "SELECT COUNT(*), COUNT(\"status\") FROM \"sales\".\"orders\"('2026', 'KR')");
        assertThat(valuesSent()).startsWith(
                "SELECT \"status\", COUNT(*) FROM \"sales\".\"orders\"('2026', 'KR') WHERE \"status\" IS NOT NULL");
    }

    @Test
    void argumentsThatNeedARequestAttributeAreRefusedWithThatReason() {
        connect(ConnectionType.JDBC);
        manifest(7L, rule("relation", "{{dept}}"));

        // 수집을 누른 사람의 속성은 Operator 의 것이 아니다 — 실려 와도 채우지 않는다.
        RequestAttributeContext.supplyWith(RequestAttributes.of(Map.of("dept", "D1")), () -> service.collect(RULE_ID));

        verifyNoInteractions(executor);
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(store).recordFailure(eq(PROFILE_ID), message.capture());
        assertThat(message.getValue()).contains("Request Attribute").doesNotContain("오류 ID");
    }

    @Test
    void aDelegatedStatementLeavesTheArgumentToTheGateway() {
        connect(ConnectionType.PROXY);
        manifest(7L, rule("relation", "{{dept}}"));

        service.collect(RULE_ID);

        assertThat(countsSent()).endsWith("FROM \"sales\".\"orders\"({{dept}})");
    }

    @Test
    void aSameNamedTableOfAnotherDbSourceLendsNoArguments() {
        connect(ConnectionType.JDBC);
        manifest(8L, rule("relation", "'2026'"));

        service.collect(RULE_ID);

        assertThat(countsSent()).endsWith("FROM \"sales\".\"orders\"");
    }

    private void connect(ConnectionType type) {
        when(universeService.dbConnectionForBinding(LOCATION.universeSourceId())).thenReturn(Optional.of(
                DbSource.builder().id(3L).dbType(DbType.POSTGRESQL).connectionType(type).build()));
    }

    @SafeVarargs
    private void manifest(Long sourceId, Map<String, Object>... rules) {
        when(loader.loadSemanticLayer()).thenReturn(Map.of("semantic_tables", List.of(Map.of(
                "name", "orders", "universe_source_id", sourceId,
                "node_relation", Map.of("alias", "orders", "schema_name", "sales"),
                "columns", List.of(Map.of("name", "status", "column", "status")),
                "access_rules", List.of(rules)))));
    }

    private static Map<String, Object> rule(String type, String expression) {
        return Map.of("type", type, "enforcement", "mandatory", "expression", expression);
    }

    private String countsSent() {
        ArgumentCaptor<ExecutableSql> sent = ArgumentCaptor.forClass(ExecutableSql.class);
        verify(executor).execute(sent.capture(), any(), anyString(), eq(OPERATOR), any());
        return sent.getValue().sql();
    }

    private String valuesSent() {
        ArgumentCaptor<ExecutableSql> sent = ArgumentCaptor.forClass(ExecutableSql.class);
        verify(executor).streamBounded(sent.capture(), any(), any(), anyString(), eq(OPERATOR), any(), any());
        return sent.getValue().sql();
    }
}
