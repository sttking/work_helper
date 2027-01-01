package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sl.ExportScope;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-11-03, 한 배포 main 의 Eval Case 3건의 {@code altGoldSqls} 가 {@code [[, {, ", s, q, l, …}
 * 로 저장돼 편집 화면에서 대체 Gold 가 비어 보였다. 가져오기가 파일의 JSON 칸을 모양 검사 없이 {@code String.valueOf}
 * 로 저장해, 글자 배열이든 객체 배열이든 Java 의 toString 모양이 그대로 남았다. JSON 칸은 export 가 쓰는 모양의 값이면
 * JSON 으로 저장되고, 읽히지 않는 값은 저장되지 않은 채 몇 번째 항목인지 경고로 남는다.
 *
 * Rule: SL-C9
 */
class EvalCaseImportJsonFieldShapeTest extends BaseUniverseIntegrationTest {

    private static final String ALT_JSON = "[{\"sql\":\"SELECT 1\",\"reason\":\"r\"}]";

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalCaseVersionService evalCaseVersionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SlVersionService versionService;
    @Autowired private DbSourceRepository dbConnectionRepository;

    private Long universeId;

    @BeforeEach
    void setUp() {
        Integer connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("tc").status("ACTIVE").build()).getId().intValue();
        universeId = universeIdFor(connectionId);
        if (versionService.findMainVersionForUniverse(universeId).isEmpty()) {
            versionService.createVersionForUniverse(universeId, "init");
        }
    }

    @Test
    void anArrayOfObjectsIsStoredAsJsonTheReaderReads() {
        Long target = branch();
        Map<String, Object> item = entry("q1", "SELECT 1");
        item.put("altGoldSqls", List.of(Map.of("sql", "SELECT 1", "reason", "r")));

        importCases(target, item);

        assertThat(EvalCrudService.parseAltGoldSqls(null, storedAltGold(target, "q1")))
                .containsExactly(new AltGoldSql("SELECT 1", "r"));
    }

    @Test
    void aCharacterArrayIsNotStored_theBranchKeepsItsValueAndTheImportWarns() {
        Long target = branch();
        EvalCaseRequest existing = caseOf("q1", "SELECT 1");
        existing.setAltGoldSqls(List.of(new AltGoldSql("SELECT 2", "kept")));
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, target, List.of(existing)));
        String before = storedAltGold(target, "q1");
        Map<String, Object> item = entry("q1", "SELECT 1");
        item.put("altGoldSqls", ALT_JSON.chars().mapToObj(c -> String.valueOf((char) c)).toList());

        Map<String, Object> summary = importCases(target, item);

        assertThat(storedAltGold(target, "q1")).isEqualTo(before);
        assertThat(warnings(summary)).anySatisfy(w -> assertThat(w).contains("1번째 항목").contains("altGoldSqls"));
    }

    @Test
    void textThatIsNotTheFieldsJsonIsNotStoredAndWarns() {
        Long target = branch();
        Map<String, Object> item = entry("q1", "SELECT 1");
        item.put("altGoldSqls", "[{sql=SELECT 1, reason=r}]");

        Map<String, Object> summary = importCases(target, item);

        assertThat(storedAltGold(target, "q1")).isNull();
        assertThat(warnings(summary)).anySatisfy(w -> assertThat(w).contains("1번째 항목").contains("altGoldSqls"));
    }

    // ── 준비물 ──

    private Long branch() {
        return versionService.createBranchForUniverse(universeId, "tc-" + UUID.randomUUID().toString().substring(0, 6),
                "b", "tester").getVersionId();
    }

    private Map<String, Object> importCases(Long versionId, Map<String, Object> item) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("evalCases", List.of(item));
        return exportImportService.mergeImport(versionId, payload, ExportScope.SL);
    }

    private static EvalCaseRequest caseOf(String question, String goldSql) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql(goldSql);
        return c;
    }

    private static Map<String, Object> entry(String question, String goldSql) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("inputQuestion", question);
        m.put("goldSql", goldSql);
        return m;
    }

    private String storedAltGold(Long versionId, String question) {
        return evalCaseVersionService.snapshotForDiff(versionId).values().stream()
                .filter(s -> question.equals(s.question())).findFirst().orElseThrow()
                .fields().get(EvalCrudService.FIELD_ALT_GOLD_SQLS);
    }

    @SuppressWarnings("unchecked")
    private static List<String> warnings(Map<String, Object> summary) {
        Object w = summary.get("warnings");
        return w == null ? List.of() : (List<String>) w;
    }
}
