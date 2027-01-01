package com.daquv.quvi.service.columnprofile;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ColumnProfile;
import com.daquv.quvi.entity.ColumnProfileValue;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DecodingRuleKind;
import com.daquv.quvi.entity.DecodingSite;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — profile 은 그 Operator 의 권한으로만 수집된다: Operator 가 더 이상 유효하지 않으면 고객 DB 에 문장을 보내지 않고
 * 다른 신원으로 대신하지도 않으며, 수집은 실패로 남되 앞선 수집의 수치와 값은 그대로 남는다.
 *
 * Rule: CP-I3
 */
class ColumnProfileOperatorTest extends BaseIntegrationTest {

    @Autowired private ColumnProfileStore store;
    @Autowired private DesignatedOperator designatedOperator;
    @Autowired private ColumnProfileRepository profileRepository;
    @Autowired private ColumnProfileValueRepository valueRepository;
    @Autowired private UniverseRepository universeRepository;

    private final ColumnProfileTargets targets = mock(ColumnProfileTargets.class);
    private final PhysicalSqlGateway gateway = mock(PhysicalSqlGateway.class);
    private final SqlExecutor executor = mock(SqlExecutor.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final InformationSchemaService schemas = mock(InformationSchemaService.class);

    private ColumnProfileCollectionService service;
    private Long universeId;

    private static final Long RULE_ID = 41L;
    private static final String GONE = "operator-who-left";
    private static final Location LOCATION = new Location(7L, null, "sales", "orders", "status");

    @BeforeEach
    void wire() {
        service = new ColumnProfileCollectionService(targets, store, designatedOperator, gateway, executor,
                universeService, null, null, schemas);
        universeId = universeRepository.save(Universe.builder().name("u").build()).getUniverseId();
        DecodingRule rule = DecodingRule.builder()
                .id(RULE_ID).universeId(universeId).versionId(2L)
                .kind(DecodingRuleKind.VALUE_PENALTY).site(DecodingSite.VALUE)
                .targetSourceId(LOCATION.universeSourceId()).targetSchemaName(LOCATION.schemaName())
                .targetTableName(LOCATION.tableName()).targetColumnName(LOCATION.columnName())
                .targetKey(LOCATION.digest()).enabled(true)
                .build();
        when(targets.forRule(RULE_ID)).thenReturn(new ColumnProfileTargets.Target(rule, LOCATION, GONE));
    }

    @Test
    void invalidOperator_failsWithoutRunning_andKeepsThePreviousValues() {
        ColumnProfile before = store.ensure(universeId, LOCATION, GONE);
        store.recordSuccess(before.getId(), new ColumnProfileStore.Measured(5L, 1L,
                List.of(new Object[]{"A", 3L}, new Object[]{"B", 1L}), false));

        ColumnProfile after = service.collect(RULE_ID);

        assertThat(after.getId()).isEqualTo(before.getId());
        assertThat(after.getLastCollectionStatus()).isEqualTo(ColumnProfileStore.FAILED);
        assertThat(after.getLastCollectionMessage()).contains(GONE);
        ColumnProfile reread = profileRepository.findById(before.getId()).orElseThrow();
        assertThat(reread.getRowCount()).isEqualTo(5L);
        assertThat(reread.getNullCount()).isEqualTo(1L);
        assertThat(reread.getValuesComplete()).isTrue();
        assertThat(valueRepository.findByProfileId(before.getId())).extracting(ColumnProfileValue::getItemValue)
                .containsExactlyInAnyOrder("A", "B");
        verifyNoInteractions(gateway, executor);
    }
}
