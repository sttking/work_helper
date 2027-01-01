package com.daquv.quvi.service.sl;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Map;
import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Purpose: property — Semantic Layer export 가 내는 SQL 문장 수는 Semantic Table 수와 무관한 상수다. table 마다
 * semantic column·설명·Access Rule 을 따로 읽으면 table 수만큼 는다.
 */
class ExportStatementCountTest extends BaseSlIntegrationTest {

    @Autowired private SlExportImportService exportImportService;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticAccessRuleRepository accessRuleRepository;
    @Autowired private TextStoreService textStoreService;
    @PersistenceContext private EntityManager em;

    private int nextVersion = 1;

    @Test
    void exportStatementCountIndependentOfTableCount() {
        Long small = seed(2);
        Long large = seed(25);

        long smallCount = countExportStatements(small);
        long largeCount = countExportStatements(large);

        assertThat(largeCount).isEqualTo(smallCount);
    }

    @Test
    void exportCarriesEachTablesOwnColumnsDescriptionsAndAccessRules() {
        Long versionId = seed(3);

        Map<String, Object> exported = exportImportService.exportVersion(versionId, ExportScope.SL);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tables = (List<Map<String, Object>>) exported.get("tables");
        assertThat(tables).hasSize(3);
        for (Map<String, Object> table : tables) {
            String name = (String) table.get("name");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> columns = (List<Map<String, Object>>) table.get("columns");
            assertThat(columns).extracting(c -> c.get("name")).containsExactly(name + "_a", name + "_b");
            assertThat(columns).extracting(c -> c.get("description"))
                    .containsExactly("desc " + name + "_a", "desc " + name + "_b");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rules = (List<Map<String, Object>>) table.get(AccessRuleType.MANIFEST_KEY);
            assertThat(rules).extracting(r -> r.get("expression")).containsExactly("owner = '" + name + "'");
        }
    }

    private long countExportStatements(Long versionId) {
        em.flush();
        em.clear();
        // 이 테스트 트랜잭션의 세션이 낸 문장만 센다 — 같은 컨텍스트의 @Scheduled tick 은 세지 않는다.
        PreparedStatementCounter counter = new PreparedStatementCounter();
        em.unwrap(Session.class).addEventListeners(counter);
        counter.count = 0;
        exportImportService.exportVersion(versionId, ExportScope.SL);
        long count = counter.count;
        em.clear();
        return count;
    }

    private Long seed(int tables) {
        // 소스가 실제로 있어야 export 가 소스 손잡이를 한 번 풀고 끝낸다 — 없는 소스는 table 마다 다시 찾는다.
        Integer connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("orders").status("ACTIVE").build()).getId().intValue();
        Long versionId = versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(connectionId)).version(nextVersion)
                .branchName("export-count-" + nextVersion++).status(LayerVersionStatus.ACTIVE).build())
                .getVersionId();
        for (int i = 0; i < tables; i++) {
            String name = "t" + i;
            SemanticTable table = tableRepository.save(SemanticTable.builder()
                    .versionId(versionId).universeSourceId(universeSourceIdFor(connectionId))
                    .name(name).tableName(name).build());
            for (String suffix : List.of("_a", "_b")) {
                SemanticColumn column = columnRepository.save(SemanticColumn.builder()
                        .versionId(versionId).tableId(table.getTableId())
                        .name(name + suffix).column(name + suffix).type("string")
                        .visibility(ColumnVisibility.INCLUDED).build());
                textStoreService.write(TextStoreEntityType.GRAPH_COLUMN,
                        SlTextStoreKey.of(versionId, column.getColumnId()), "description",
                        "desc " + name + suffix);
            }
            accessRuleRepository.save(SemanticAccessRule.builder()
                    .versionId(versionId).tableId(table.getTableId())
                    .ruleType(AccessRuleType.WHERE).enforcement(AccessRuleEnforcement.MANDATORY)
                    .expression("owner = '" + name + "'").build());
        }
        em.flush();
        return versionId;
    }

    private static final class PreparedStatementCounter implements SessionEventListener {
        private long count;

        @Override
        public void jdbcPrepareStatementStart() {
            count++;
        }
    }
}
