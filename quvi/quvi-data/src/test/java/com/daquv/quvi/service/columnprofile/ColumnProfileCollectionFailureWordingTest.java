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
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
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
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 제품이 짠 Column Profile 수집 문장을 DB 가 거부해도 그 원문(드라이버 문구)은 profile 의 수집 메시지에
 * 남지 않고 정해진 문구와 오류 ID 만 남는다. 사람이 고칠 수 있는 거절(없는 소스)은 그 문구 그대로 남는다.
 *
 * Rule: SS-I9
 */
class ColumnProfileCollectionFailureWordingTest {

    private static final Long RULE_ID = 41L;
    private static final Long PROFILE_ID = 9L;
    private static final String OPERATOR = "operator1";
    private static final Location LOCATION = new Location(7L, null, "sales", "orders", "status");
    private static final DbSource CONNECTION = DbSource.builder().id(3L).dbType(DbType.POSTGRESQL).build();
    private static final String RAW = "relation \"secret_table\" does not exist at 10.0.0.5";

    private final ColumnProfileTargets targets = mock(ColumnProfileTargets.class);
    private final ColumnProfileStore store = mock(ColumnProfileStore.class);
    private final DesignatedOperator designatedOperator = mock(DesignatedOperator.class);
    private final PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final InformationSchemaService schemas = mock(InformationSchemaService.class);

    private ColumnProfileCollectionService service;

    @BeforeEach
    void wire() {
        service = new ColumnProfileCollectionService(targets, store, designatedOperator, gateway, executor,
                universeService, null, null, schemas);
        service.setQueryGuardGate(mock(QueryGuardGateService.class));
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
        when(gateway.unshaped(anyString(), eq(CONNECTION), anyString(), eq(OPERATOR), any()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
    }

    @Test
    void theDatabasesRefusalOfTheCountingStatementIsShownAsTheFixedWordingWithAnErrorId() {
        when(universeService.dbConnectionForBinding(LOCATION.universeSourceId())).thenReturn(Optional.of(CONNECTION));
        when(executor.execute(any(), eq(CONNECTION), anyString(), eq(OPERATOR), any()))
                .thenThrow(new StatementRefusedException("Query Execution Failed: " + RAW, null));

        service.collect(RULE_ID);

        assertThat(shownMessage()).contains("오류 ID").doesNotContain(RAW).doesNotContain("secret_table");
    }

    @Test
    void aRefusalThePersonCanActOnKeepsItsSentence() {
        when(universeService.dbConnectionForBinding(LOCATION.universeSourceId())).thenReturn(Optional.empty());

        service.collect(RULE_ID);

        assertThat(shownMessage()).contains("DB Source 를 찾을 수 없습니다").doesNotContain("오류 ID");
    }

    @Test
    void aDbProxyQueryFailureIsShownAsTheFixedWordingWithAnErrorId() {
        when(universeService.dbConnectionForBinding(LOCATION.universeSourceId())).thenReturn(Optional.of(CONNECTION));
        when(executor.execute(any(), eq(CONNECTION), anyString(), eq(OPERATOR), any()))
                .thenThrow(new BusinessException(ExceptionMessage.PROXY_QUERY_FAILED, RAW));

        service.collect(RULE_ID);

        assertThat(shownMessage()).contains("오류 ID").doesNotContain(RAW);
    }

    private String shownMessage() {
        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(store).recordFailure(eq(PROFILE_ID), message.capture());
        return message.getValue();
    }
}
