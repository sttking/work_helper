package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.document.DocumentQueryReader;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 문서 문장은 Universe 를 옮겨 갈 때 함께 가고, 들여오는 쪽에서 서지 못하는 문장은
 * 들어오지 않는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>export 는 문장의 이름·서술·SQL 과 나갈 소스의 손잡이를 싣는다 — 소스 손잡이가 없으면 소스를 여럿 든
 *       Universe 에서 문장이 어느 DB 로 갈지 정할 수 없다.</li>
 *   <li>import 는 등록과 같은 시험 실행을 지난다. 실행하지 못했거나 계약을 못 채운 문장은 저장하지 않고
 *       결과 경고에 남긴다 — 글자만 들이면 원천 identity 의 모양(키 구성)을 채울 수 없다.</li>
 * </ul>
 *
 * Rule: DOC-C7
 */
@DisplayName("Document Query export/import")
class DocumentQueryExportImportTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private DocumentQueryRepository documentQueryRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private DbSourceRepository dbConnectionRepository;

    /** export 가 소스 손잡이를 주는 것은 연결이 실재하는 binding 뿐이라 연결을 실제로 세운다. */
    private Integer connection() {
        return dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("docs").status("ACTIVE").build()).getId().intValue();
    }

    @Test
    @DisplayName("export 는 문장의 이름·서술·SQL·소스 손잡이를 싣는다")
    @SuppressWarnings("unchecked")
    void exportCarriesTheStatementAndItsSource() {
        Integer connectionId = connection();
        Long universeId = universeIdFor(connectionId);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "initial main");
        DocumentQuery query = documentQueryRepository.save(DocumentQuery.builder()
                .universeId(universeId).versionId(main.getVersionId()).ref(0L)
                .universeSourceId(universeSourceIdFor(connectionId))
                .name("thread").description("상담 스레드").keyColumns("doc_key")
                .hasUpdatedAt(false).operatorUserId("curator").build());
        textStoreService.write(TextStoreEntityType.DOCUMENT_QUERY, String.valueOf(query.getId()),
                DocumentQueryReader.FIELD_SQL, "SELECT id AS doc_key, text AS body FROM t");

        Map<String, Object> exported = exportImportService.exportVersion(main.getVersionId(), ExportScope.SL);

        List<Map<String, Object>> queries = (List<Map<String, Object>>) exported.get("documentQueries");
        assertThat(queries).singleElement().satisfies(q -> {
            assertThat(q).containsEntry("name", "thread")
                    .containsEntry("description", "상담 스레드")
                    .containsEntry("sql", "SELECT id AS doc_key, text AS body FROM t")
                    .doesNotContainKey("operatorUserId");
            assertThat(q.get("sourceRef")).as("소스 손잡이가 없으면 들여오는 쪽이 짝지을 수 없다").isNotNull();
        });
        List<Map<String, Object>> sources = (List<Map<String, Object>>) exported.get("sources");
        assertThat(sources).extracting(s -> s.get("ref")).contains(queries.get(0).get("sourceRef"));
    }

    @Test
    @DisplayName("시험 실행을 지나지 못한 문장은 들이지 않고 경고로 남긴다")
    @SuppressWarnings("unchecked")
    void aStatementThatCannotStandIsNotImported() {
        Long universeId = universeIdFor(connection());
        versionService.createVersionForUniverse(universeId, "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "doc-import", "import", "tester");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(), Map.of(
                "documentQueries", List.of(Map.of(
                        "name", "broken", "description", "계약을 못 채운다",
                        "sql", "SELECT id FROM no_such_table"))),
                ExportScope.SL);

        assertThat(documentQueryRepository.findByVersionIdAndName(branch.getVersionId(), "broken"))
                .as("키 구성을 모르는 문장이 저장되면 원천이 서지도, 거둬지지도 못한 채 앉는다").isEmpty();
        assertThat((Map<String, Object>) summary.get("documentQueries")).containsEntry("skipped", 1);
        assertThat((List<String>) summary.get("warnings")).anyMatch(w -> w.startsWith("Document Query 'broken'"));
    }
}
