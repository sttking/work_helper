package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import javax.sql.DataSource;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;

/**
 * Purpose: invariant — 옛 수집 상태 column 이 있는데 그 값을 읽지 못하면 옛 Code Mapping 행을 지우지 않는다. 상태 없이
 * 옮기고 옛 행을 지우면 마지막 수집 시각·상태·메시지를 다음 기동이 되찾을 길이 없고, 자동 수집은 그 수집을 한 번도
 * 돌지 않은 것으로 보고 곧바로 다시 돈다.
 */
class CodeMappingLegacyStatusReadFailureTest {

    private static final Long UNIVERSE_ID = 7L;

    private final List<CodeMapping> legacyRows = new ArrayList<>();
    private CodeMappingVersionAxisMigration migration;

    @BeforeEach
    void setUp() throws SQLException {
        legacyRows.add(CodeMapping.builder().id(1L).universeId(UNIVERSE_ID).columnHint("bank_cd")
                .collectionQuery("SELECT name, code_value FROM bank").collectionOperatorUserId("op").build());

        // 옛 행 저장소를 리스트 하나로 대신한다 — 결과는 리스트에 남은 행으로 본다.
        CodeMappingRepository codeMappingRepository = mock(CodeMappingRepository.class);
        when(codeMappingRepository.findByVersionIdIsNullOrderByUniverseIdAscIdAsc())
                .thenAnswer(inv -> List.copyOf(legacyRows));
        when(codeMappingRepository.findByUniverseIdAndVersionIdIsNullOrderByIdAsc(UNIVERSE_ID))
                .thenAnswer(inv -> List.copyOf(legacyRows));
        when(codeMappingRepository.save(any(CodeMapping.class))).thenAnswer(inv -> inv.getArgument(0));
        doAnswer(inv -> legacyRows.remove(inv.<CodeMapping>getArgument(0)))
                .when(codeMappingRepository).delete(any(CodeMapping.class));

        CodeValueRepository codeValueRepository = mock(CodeValueRepository.class);
        when(codeValueRepository.findByCodeMappingIdIn(any())).thenReturn(List.of());
        CodeCollectionRepository codeCollectionRepository = mock(CodeCollectionRepository.class);
        when(codeCollectionRepository.save(any(CodeCollection.class))).thenAnswer(inv -> inv.getArgument(0));
        LayerVersionRepository layerVersionRepository = mock(LayerVersionRepository.class);
        when(layerVersionRepository.findByUniverseIdOrderByVersionDesc(UNIVERSE_ID))
                .thenReturn(List.of(LayerVersion.builder().universeId(UNIVERSE_ID).version(1).build()));

        // column 은 있다고 답하고, 그 값을 읽는 SELECT 는 실패한다(잠금 대기 초과·연결 끊김 같은).
        ResultSet column = mock(ResultSet.class);
        when(column.next()).thenReturn(true);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);
        when(meta.getColumns(isNull(), isNull(), anyString(), anyString())).thenReturn(column);
        Connection conn = mock(Connection.class);
        when(conn.getMetaData()).thenReturn(meta);
        when(conn.prepareStatement(anyString())).thenThrow(new SQLException("lock wait timeout"));
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(conn);

        migration = new CodeMappingVersionAxisMigration(codeMappingRepository, codeValueRepository,
                codeCollectionRepository, mock(CodeAutoValueRepository.class), layerVersionRepository,
                mock(PlatformTransactionManager.class), dataSource, mock(ApplicationEventPublisher.class),
                mock(EntityManager.class));
    }

    @Test
    void bootMigrationLeavesLegacyRowsForTheNextBoot() {
        migration.migrateAll();

        assertThat(legacyRows).extracting(CodeMapping::getId).containsExactly(1L);
    }

    @Test
    void adoptionThrowsSoItsTransactionRollsBack() {
        assertThatThrownBy(() -> migration.migrateUniverse(UNIVERSE_ID)).isInstanceOf(IllegalStateException.class);

        assertThat(legacyRows).extracting(CodeMapping::getId).containsExactly(1L);
    }
}
