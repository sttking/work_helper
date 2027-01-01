package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.document.DocumentQueryReader;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — JSON import sets no Encryption Key Name or Decryption Key Name on a column that a Document Query
 * already on the target Branch reads: that column keeps none, with a warning, and a column no Document Query reads takes
 * its key names as before.
 *
 * Rule: PX-IENC8
 */
@DisplayName("JSON import — a column a Document Query reads takes no key name")
class ImportDoesNotSetAKeyNameOnAColumnADocumentQueryReadsTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private DocumentQueryRepository documentQueryRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private DbSourceRepository dbConnectionRepository;

    @Test
    @DisplayName("Document Query 가 읽는 컬럼에는 키 이름을 걸지 않고 경고하며, 읽지 않는 컬럼에는 건다")
    @SuppressWarnings("unchecked")
    void keyNamesAreSkippedOnlyForTheColumnADocumentQueryReads() {
        // Document Query 의 소스 손잡이가 실재하는 연결을 가리켜야 문장을 해석할 수 있다.
        Integer connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("docs").status("ACTIVE").build()).getId().intValue();
        Long universeId = universeIdFor(connectionId);
        versionService.createVersionForUniverse(universeId, "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "key-import", "import", "tester");
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(connectionId))
                .name("emp").tableName("t_emp").build());
        SemanticColumn memo = column(table, "memo");
        SemanticColumn ssn = column(table, "ssn");
        DocumentQuery query = documentQueryRepository.save(DocumentQuery.builder()
                .universeId(universeId).versionId(branch.getVersionId()).ref(0L)
                .universeSourceId(universeSourceIdFor(connectionId))
                .name("memos").keyColumns("doc_key").hasUpdatedAt(false).operatorUserId("curator").build());
        textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                DocumentQueryReader.FIELD_SQL, "SELECT id AS doc_key, memo AS body FROM t_emp");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                Map.of("tables", List.of(tableJson(List.of(keyed("memo"), keyed("ssn"))))), ExportScope.SL);

        SemanticColumn importedMemo = reload(memo);
        assertThat(importedMemo.hasKeyName()).as("문서 문장이 읽는 컬럼에는 키 이름이 걸리지 않는다").isFalse();
        SemanticColumn importedSsn = reload(ssn);
        assertThat(importedSsn.getEncKey()).isEqualTo("t_emp.ssn");
        assertThat(importedSsn.getDecKey()).isEqualTo("t_emp.ssn");
        assertThat((List<String>) summary.get("warnings"))
                .anyMatch(w -> w.contains("'memo'") && w.contains("정하지 않았다") && w.contains("memos"));
    }

    private SemanticColumn column(SemanticTable table, String name) {
        return columnRepository.save(SemanticColumn.builder()
                .versionId(table.getVersionId()).tableId(table.getTableId())
                .name(name).column(name).visibility(ColumnVisibility.INCLUDED).type("VARCHAR").build());
    }

    private SemanticColumn reload(SemanticColumn column) {
        return columnRepository.findById(new SemanticColumn.PK(column.getColumnId(), column.getVersionId()))
                .orElseThrow();
    }

    private static Map<String, Object> tableJson(List<Map<String, Object>> columns) {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("name", "emp");
        table.put("tableName", "t_emp");
        table.put("columns", columns);
        return table;
    }

    private static Map<String, Object> keyed(String name) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("name", name);
        column.put("column", name);
        column.put("encKey", "t_emp." + name);
        column.put("decKey", "t_emp." + name);
        return column;
    }
}
