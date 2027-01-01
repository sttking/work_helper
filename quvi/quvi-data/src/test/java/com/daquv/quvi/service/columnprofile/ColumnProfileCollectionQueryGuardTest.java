package com.daquv.quvi.service.columnprofile;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseService;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Column Profile 수집의 집계 문장도 고객 DB 로 나가므로 그 DB Source 의 Query Guard 판정을 받는다. 막히면 DB 로
 * 나가지 않고, 수집은 실패로 남되 그 사유가 Operator 화면에 그대로 보인다.
 *
 * Rule: YJ-Q029
 */
class ColumnProfileCollectionQueryGuardTest {

    private static final Long RULE_ID = 41L;
    private static final Long PROFILE_ID = 9L;
    private static final String OPERATOR = "operator1";
    private static final Location LOCATION = new Location(7L, null, "sales", "orders", "status");
    private static final DbSource CONNECTION = DbSource.builder().id(3L).dbType(DbType.POSTGRESQL).build();

    private final ColumnProfileTargets targets = mock(ColumnProfileTargets.class);
    private final ColumnProfileStore store = mock(ColumnProfileStore.class);
    private final DesignatedOperator designatedOperator = mock(DesignatedOperator.class);
    private final PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final InformationSchemaService schemas = mock(InformationSchemaService.class);
    private final QueryGuardGateService gate = mock(QueryGuardGateService.class);

    private ColumnProfileCollectionService service;

    @BeforeEach
    void wire() {
        service = new ColumnProfileCollectionService(targets, store, designatedOperator, gateway, executor,
                universeService, null, null, schemas);
        service.setQueryGuardGate(gate);
        DecodingRule rule = DecodingRule.builder()
                .id(RULE_ID).universeId(1L).versionId(2L)
                .kind(DecodingRuleKind.VALUE_PENALTY).site(DecodingSite.VALUE)
                .targetSourceId(LOCATION.universeSourceId()).targetSchemaName(LOCATION.schemaName())
                .targetTableName(LOCATION.tableName()).targetColumnName(LOCATION.columnName())
                .targetKey(LOCATION.digest()).enabled(true)
                .build();
        when(targets.forRule(RULE_ID)).thenReturn(new ColumnProfileTargets.Target(rule, LOCATION, OPERATOR));
        ColumnProfile profile = ColumnProfile.builder().id(PROFILE_ID).build();
        when(store.ensure(1L, LOCATION, OPERATOR)).thenReturn(profile);
        when(store.recordFailure(eq(PROFILE_ID), anyString())).thenReturn(profile);
        when(universeService.dbConnectionForBinding(LOCATION.universeSourceId())).thenReturn(Optional.of(CONNECTION));
        when(gateway.unshaped(anyString(), eq(CONNECTION), anyString(), eq(OPERATOR), any()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
    }

    @Test
    void aTableWithNoSchemaIsCountedInTheDbSourcesDefaultSchema() {
        Location noSchema = new Location(7L, null, null, "orders", "status");
        ColumnProfileTargets.Target target = targets.forRule(RULE_ID);
        when(targets.forRule(RULE_ID)).thenReturn(new ColumnProfileTargets.Target(target.rule(), noSchema, OPERATOR));
        when(store.ensure(1L, noSchema, OPERATOR)).thenReturn(ColumnProfile.builder().id(PROFILE_ID).build());
        when(schemas.resolveSchema(null, CONNECTION)).thenReturn("shop");
        ArgumentCaptor<String> judged = ArgumentCaptor.forClass(String.class);
        when(gate.evaluate(judged.capture(), eq(CONNECTION), eq(OPERATOR), any()))
                .thenReturn(QueryGuardGateDecision.blocked("heavy", CONNECTION.getId()));

        service.collect(RULE_ID);

        assertThat(judged.getValue()).endsWith(" FROM shop.\"orders\"");
    }

    @Test
    void aBlockedCountKeepsTheCollectionOffTheCustomerDbAndSaysWhy() {
        when(gate.evaluate(anyString(), eq(CONNECTION), eq(OPERATOR), any()))
                .thenReturn(QueryGuardGateDecision.blocked("heavy", CONNECTION.getId()));

        service.collect(RULE_ID);

        verifyNoInteractions(executor);
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(store).recordFailure(eq(PROFILE_ID), message.capture());
        assertThat(message.getValue()).contains(QueryGuardGateDecision.ERROR_MESSAGE_PREFIX);
    }
}
