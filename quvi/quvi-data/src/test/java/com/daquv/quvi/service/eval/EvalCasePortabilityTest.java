package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.ExpectedCall;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.dto.eval.TrajectoryExpectation;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.ExportScope;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import org.assertj.core.api.InstanceOfAssertFactories;

/**
 * Purpose: invariant — Semantic Layer 파일의 {@code evalCases} 는 그 version 의 Eval Case 전체 선언이다. 내보낸 것을
 * 다른 Branch 로 들이면 diff 가 보는 모든 칸이 같아지고, 들이는 Branch 의 Eval Case 는 파일로 덮어쓰인다 — 짝이 없는
 * 것은 지워지고, 짝이 있는 것은 행을 지킨 채 고쳐지고, 새것은 더해진다. block 이 없는 옛 파일은 Eval Case 를 건드리지
 * 않고, 같은 파일을 다시 들이면 아무것도 바뀌지 않는다. main 은 어느 경우에도 그대로다. 값이 JSON 인 칸은 파일에
 * 문자열이 아니라 JSON 값으로 실려, 파일 text 를 거쳐도 같은 값으로 돌아온다.
 *
 * Rule: SL-C9, TI-I19, TI-I43, TI-A104
 */
class EvalCasePortabilityTest extends BaseUniverseIntegrationTest {

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalCaseVersionService evalCaseVersionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SlVersionService versionService;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ObjectMapper objectMapper;

    private Integer connectionId;
    private Long universeId;
    private Long mainId;

    @BeforeEach
    void setUp() {
        // export 가 소스 손잡이를 주는 것은 연결이 실재하는 binding 뿐이라 연결을 실제로 세운다.
        connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("tc").status("ACTIVE").build()).getId().intValue();
        universeId = universeIdFor(connectionId);
        mainId = versionService.findMainVersionForUniverse(universeId)
                .map(LayerVersion::getVersionId)
                .orElseGet(() -> versionService.createVersionForUniverse(universeId, "init").getVersionId());
    }

    @Test
    void exportedCasesImportedIntoAnotherBranchMatchOnEveryDiffField() {
        Long from = branch();
        Long binding = universeSourceIdFor(connectionId);
        EvalCaseRequest rich = caseOf("월별 매출 합계", "SELECT month, SUM(amt)\nFROM sales\nGROUP BY month");
        rich.setDescription("월 단위");
        rich.setGoldSourceId(binding);
        rich.setTolerance(0.01);
        rich.setIgnoreRowOrder(false);
        rich.setAllowExtraColumn(true);
        rich.setMaxTotalToolCalls(7);
        rich.setToolLimits(List.of(toolLimit("ExecuteSql", 3), toolLimit("GetTableSchema", 2)));
        FollowUpTurn turn = new FollowUpTurn();
        turn.setQuestion("작년은?");
        turn.setGoldSql("SELECT 1");
        turn.setGoldSourceId(binding);
        rich.setFollowUpTurns(List.of(turn));
        add(from, rich, caseOf("고객 수", "SELECT COUNT(*) FROM customer"));

        Map<String, Object> exported = exportImportService.exportVersion(from, ExportScope.SL);
        Long to = branch();
        Map<String, Object> summary = exportImportService.mergeImport(to, exported, ExportScope.SL);

        assertThat(summary.get("evalCases")).isEqualTo(Map.of("added", 2, "updated", 0, "deleted", 0));
        assertThat(fieldsByQuestion(to)).isEqualTo(fieldsByQuestion(from));
        assertThat(questionsOn(mainId)).as("main 은 그대로다").isEmpty();
    }

    @Test
    void theJsonFieldsTravelAsJsonValuesAndSurviveTheFileText() throws Exception {
        Long from = branch();
        Long binding = universeSourceIdFor(connectionId);
        EvalCaseRequest rich = caseOf("월별 전자카드 가입", "SELECT 1");
        rich.setAltGoldSqls(List.of(
                new AltGoldSql("SELECT \"월\", COUNT(*)\nFROM DM.TB_CARD\nWHERE NM LIKE '%카드%'", "DM. 접두어"),
                new AltGoldSql("SELECT 2", "상수 결과")));
        TrajectoryExpectation trajectory = new TrajectoryExpectation();
        trajectory.setExpectedCalls(List.of(new ExpectedCall("ExecuteSql", null)));
        rich.setTrajectory(trajectory);
        rich.setEvalSplit("heldOut");
        FollowUpTurn turn = new FollowUpTurn();
        turn.setQuestion("작년은?");
        turn.setGoldSql("SELECT 3");
        turn.setGoldSourceId(binding);
        rich.setFollowUpTurns(List.of(turn));
        add(from, rich);

        String file = objectMapper.writerWithDefaultPrettyPrinter()
                .writeValueAsString(exportImportService.exportVersion(from, ExportScope.SL));
        Map<String, Object> item = evalCasesOf(file).get(0);
        assertThat(item.get("altGoldSqls")).as("파일을 손보는 쪽이 배열로 다룬다").isInstanceOf(List.class);
        assertThat(item.get("followUpTurns")).isInstanceOf(List.class);
        assertThat(item.get("turn0Trajectory")).isInstanceOf(Map.class);
        assertThat(item.get("evalSplit")).as("enum 이름이 아니라 시트·도구와 같은 철자로").isEqualTo("heldOut");
        assertThat(item).as("gold 실행 좌표는 이 배포의 binding id 라 손잡이로만 간다")
                .doesNotContainKey(EvalCrudService.FIELD_TURN0_GOLD_SOURCE_ID).containsKey("goldSourceRef");

        Long to = branch();
        exportImportService.mergeImport(to, parse(file), ExportScope.SL);
        assertThat(fieldsByQuestion(to)).isEqualTo(fieldsByQuestion(from));
        assertThat(exportImportService.mergeImport(to, parse(file), ExportScope.SL).get("evalCases"))
                .as("같은 파일을 다시 들이면 아무것도 바뀌지 않는다")
                .isEqualTo(Map.of("added", 0, "updated", 0, "deleted", 0));
    }

    /** 파일이 든 후속 턴의 binding id 는 다른 배포의 값이다 — 손잡이 없이 들이지 않는다(턴이 엉뚱한 소스로 채점되지 않게). */
    @SuppressWarnings("unchecked")
    @Test
    void aFollowUpTurnsRawSourceIdFromTheFileIsNotKept() throws Exception {
        Long from = branch();
        Long binding = universeSourceIdFor(connectionId);
        EvalCaseRequest rich = caseOf("월별 매출", "SELECT 1");
        FollowUpTurn turn = new FollowUpTurn();
        turn.setQuestion("작년은?");
        turn.setGoldSql("SELECT 2");
        turn.setGoldSourceId(binding);
        rich.setFollowUpTurns(List.of(turn));
        add(from, rich);
        Map<String, Object> file = parse(objectMapper.writeValueAsString(
                exportImportService.exportVersion(from, ExportScope.SL)));
        Map<String, Object> item = ((List<Map<String, Object>>) file.get("evalCases")).get(0);
        for (Map<String, Object> t : (List<Map<String, Object>>) item.get("followUpTurns")) {
            t.remove("goldSourceRef");
            t.put("goldSourceId", 999_999L); // 내보낸 배포의 id — 이 배포에서는 뜻이 없다
        }

        Long to = branch();
        exportImportService.mergeImport(to, file, ExportScope.SL);

        String turns = fieldsByQuestion(to).get("월별 매출").get(EvalCrudService.FIELD_FOLLOW_UP_TURNS);
        assertThat(turns).doesNotContain("999999").doesNotContain("goldSourceId");
    }

    /** 후속 턴의 손잡이가 이 Universe 에 짝이 없으면 그 턴의 gold 실행 소스를 비우고, turn 0 처럼 알린다. */
    @SuppressWarnings("unchecked")
    @Test
    void aFollowUpTurnsUnresolvedSourceRefIsClearedWithAWarning() throws Exception {
        Long from = branch();
        Long binding = universeSourceIdFor(connectionId);
        EvalCaseRequest rich = caseOf("월별 매출", "SELECT 1");
        FollowUpTurn turn = new FollowUpTurn();
        turn.setQuestion("작년은?");
        turn.setGoldSql("SELECT 2");
        turn.setGoldSourceId(binding);
        rich.setFollowUpTurns(List.of(turn));
        add(from, rich);
        Map<String, Object> file = parse(objectMapper.writeValueAsString(
                exportImportService.exportVersion(from, ExportScope.SL)));
        Map<String, Object> item = ((List<Map<String, Object>>) file.get("evalCases")).get(0);
        ((List<Map<String, Object>>) item.get("followUpTurns")).get(0).put("goldSourceRef", "no-such-source");

        Long to = branch();
        Map<String, Object> summary = exportImportService.mergeImport(to, file, ExportScope.SL);

        String turns = fieldsByQuestion(to).get("월별 매출").get(EvalCrudService.FIELD_FOLLOW_UP_TURNS);
        assertThat(turns).doesNotContain("goldSourceId");
        assertThat(String.valueOf(summary.get("warnings"))).contains("turn 1").contains("no-such-source");
    }

    @Test
    void theOldStringArrayShapeOfAlternativeGoldStillMakesTheTrip() throws Exception {
        Long from = branch();
        add(from, caseOf("q1", "SELECT 1"));
        // 옛 모양은 지금 등록 경로가 쓰지 않는다 — 옮겨 온 배포의 저장값을 직접 둔다.
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(rowOf(from, "q1").getId()),
                "altGoldSqls", "[\"SELECT 9\"]");

        String file = objectMapper.writeValueAsString(exportImportService.exportVersion(from, ExportScope.SL));
        // 이유 없는 대체 Gold 는 짝 Eval Case 에 이미 저장돼 있을 때만 들어온다 — 새로 등록하려면 이유가 있어야 한다.
        Long to = branch();
        add(to, caseOf("q1", "SELECT 0"));
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(rowOf(to, "q1").getId()),
                "altGoldSqls", "[\"SELECT 9\"]");
        Map<String, Object> summary = exportImportService.mergeImport(to, parse(file), ExportScope.SL);

        assertThat(summary.get("evalCases")).isEqualTo(Map.of("added", 0, "updated", 1, "deleted", 0));
        assertThat(fieldsByQuestion(to)).isEqualTo(fieldsByQuestion(from));
        assertThat(String.valueOf(summary.get("warnings"))).doesNotContain("altGoldSqls");
    }

    @Test
    void importOverwritesTheBranchsCases_keepingMatchedRowsAndDeletingTheRest() {
        Long target = branch();
        add(target, caseOf("q1", "SELECT 1"), caseOf("q9", "SELECT 9"));
        Integer q1Row = rowOf(target, "q1").getId();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("evalCases", List.of(entry("q1", "SELECT 10"), entry("q2", "SELECT 2")));
        Map<String, Object> summary = exportImportService.mergeImport(target, payload, ExportScope.SL);

        assertThat(summary.get("evalCases")).isEqualTo(Map.of("added", 1, "updated", 1, "deleted", 1));
        assertThat(goldByQuestion(target)).containsOnly(Map.entry("q1", "SELECT 10"), Map.entry("q2", "SELECT 2"));
        assertThat(rowOf(target, "q1").getId()).as("짝이 있는 Eval Case 는 행·번호·이력을 지킨다").isEqualTo(q1Row);
        assertThat(evalCrudService.getEvalCases(universeId, target).get(0).getTests())
                .extracting(EvalCaseItem::getDisplayNo).containsExactlyInAnyOrder(1, 2);
    }

    // 2026-12 Agent Test 가 Eval 로 이름을 바꿨다 — 그 전에 반출해 고객이 쥔 파일은 block 이 testCases 이고 칸이 testProfile 이다.
    @Test
    void aFileExportedUnderTheFormerNamesIsReadAsTheEvalCasesBlock() {
        Long target = branch();
        add(target, caseOf("q1", "SELECT 1"), caseOf("q9", "SELECT 9"));
        Map<String, Object> former = entry("q2", "SELECT 2");
        former.put("testProfile", "viewer-a");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("testCases", List.of(entry("q1", "SELECT 10"), former));
        Map<String, Object> summary = exportImportService.mergeImport(target, payload, ExportScope.SL);

        assertThat(summary.get("evalCases")).isEqualTo(Map.of("added", 1, "updated", 1, "deleted", 1));
        assertThat(goldByQuestion(target)).containsOnly(Map.entry("q1", "SELECT 10"), Map.entry("q2", "SELECT 2"));
    }

    @Test
    void aFileWithoutTheBlockLeavesTheBranchsCasesAlone() {
        Long target = branch();
        add(target, caseOf("q1", "SELECT 1"));

        Map<String, Object> summary = exportImportService.mergeImport(target, new LinkedHashMap<>(), ExportScope.SL);

        assertThat(summary.get("evalCases")).isEqualTo(Map.of("added", 0, "updated", 0, "deleted", 0));
        assertThat(goldByQuestion(target)).containsOnly(Map.entry("q1", "SELECT 1"));
    }

    @Test
    void reimportingTheSameExportChangesNothing() {
        Long target = branch();
        Long binding = universeSourceIdFor(connectionId);
        EvalCaseRequest withTurns = caseOf("q1", "SELECT 1");
        FollowUpTurn turn = new FollowUpTurn();
        turn.setQuestion("다음은?");
        turn.setGoldSql("SELECT 2");
        turn.setGoldSourceId(binding);
        withTurns.setFollowUpTurns(List.of(turn));
        withTurns.setToolLimits(List.of(toolLimit("ExecuteSql", 3)));
        add(target, withTurns);

        Map<String, Object> exported = exportImportService.exportVersion(target, ExportScope.SL);
        Map<String, Object> summary = exportImportService.mergeImport(target, exported, ExportScope.SL);

        assertThat(summary.get("evalCases")).isEqualTo(Map.of("added", 0, "updated", 0, "deleted", 0));
    }

    @Test
    void twoCasesWithTheSameQuestionButDifferentCaseKeysBothSurviveReimport() {
        Long target = branch();
        add(target, caseOf("q1", "SELECT 1"), caseOf("q2", "SELECT 2"));
        // 두 Branch 가 같은 질문을 따로 더해 merge 한 상태 — 등록 경로는 같은 질문을 거부하므로 질문을 직접 맞춘다.
        Integer twin = rowOf(target, "q2").getId();
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(twin), "inputQuestion", "q1");

        Map<String, Object> exported = exportImportService.exportVersion(target, ExportScope.SL);
        Map<String, Object> summary = exportImportService.mergeImport(target, exported, ExportScope.SL);

        assertThat(summary.get("evalCases")).isEqualTo(Map.of("added", 0, "updated", 0, "deleted", 0));
        assertThat(evalCrudService.getEvalCases(universeId, target).get(0).getTests())
                .extracting(EvalCaseItem::getGoldSql).containsExactlyInAnyOrder("SELECT 1", "SELECT 2");
    }

    @Test
    void anEarlierItemPairedByQuestionDoesNotTakeTheCaseALaterItemPairsByCaseKey() {
        Long target = branch();
        add(target, caseOf("q1", "SELECT 1"));
        EvalCase row = rowOf(target, "q1");

        Map<String, Object> renamed = entry("q1 수정", "SELECT 2");
        renamed.put("caseKey", row.getCaseKey());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("evalCases", List.of(entry("q1", "SELECT 3"), renamed));
        Map<String, Object> summary = exportImportService.mergeImport(target, payload, ExportScope.SL);

        assertThat(summary.get("evalCases")).isEqualTo(Map.of("added", 0, "updated", 1, "deleted", 0));
        assertThat(goldByQuestion(target)).containsOnly(Map.entry("q1 수정", "SELECT 2"));
        assertThat(rowOf(target, "q1 수정").getId()).isEqualTo(row.getId());
    }

    @Test
    void anItemSkippedForALostQuestionDoesNotDeleteTheCaseItsCaseKeyNames() {
        Long target = branch();
        add(target, caseOf("q1", "SELECT 1"), caseOf("q9", "SELECT 9"));
        EvalCase row = rowOf(target, "q1");

        // 손으로 고친 파일에서 질문 한 칸이 비었다 — 건너뛴다고 알린 항목이 짝 Eval Case 를 지우면 안 된다.
        Map<String, Object> blank = entry("", "SELECT 1");
        blank.put("caseKey", row.getCaseKey());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("evalCases", List.of(blank, entry("q9", "SELECT 9")));
        Map<String, Object> summary = exportImportService.mergeImport(target, payload, ExportScope.SL);

        assertThat(summary.get("evalCases")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("added", 0).containsEntry("deleted", 0);
        assertThat(goldByQuestion(target)).containsOnly(Map.entry("q1", "SELECT 1"), Map.entry("q9", "SELECT 9"));
        assertThat(rowOf(target, "q1").getId()).isEqualTo(row.getId());
    }

    /** 파일의 turn-0 선언도 저작 경로와 같이 접는다 — 선언할 수 있는 SQL 아닌 종류만 행으로 남는다. */
    @SuppressWarnings("unchecked")
    @Test
    void turn0DeclarationFromTheFileIsSavedOnlyForADeclarableNonSqlKind() throws Exception {
        Map<String, Map<String, Object>> byQuestion = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : Map.of("q-sql", "PRODUCES_SQL", "q-error", "ERROR", "q-bogus", "REFUSES",
                "q-clarify", " ASKS_CLARIFICATION ").entrySet()) {
            Map<String, Object> item = entry(e.getKey(), "SELECT 1");
            item.put(EvalCrudService.FIELD_TURN0_OUTCOME_TYPE, e.getValue());
            byQuestion.put(e.getKey(), item);
        }
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("evalCases", List.copyOf(byQuestion.values()));

        Long to = branch();
        exportImportService.mergeImport(to, file, ExportScope.SL);

        Map<String, Map<String, String>> saved = fieldsByQuestion(to);
        assertThat(saved.get("q-sql").get(EvalCrudService.FIELD_TURN0_OUTCOME_TYPE)).isNull();
        assertThat(saved.get("q-error").get(EvalCrudService.FIELD_TURN0_OUTCOME_TYPE)).isNull();
        assertThat(saved.get("q-bogus").get(EvalCrudService.FIELD_TURN0_OUTCOME_TYPE)).isNull();
        assertThat(saved.get("q-clarify").get(EvalCrudService.FIELD_TURN0_OUTCOME_TYPE)).isEqualTo("ASKS_CLARIFICATION");
    }

    // ── 준비물 ──

    private Long branch() {
        return versionService.createBranchForUniverse(universeId, "tc-" + UUID.randomUUID().toString().substring(0, 6),
                "b", "tester").getVersionId();
    }

    private void add(Long versionId, EvalCaseRequest... cases) {
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, versionId, List.of(cases)));
    }

    private static EvalCaseRequest caseOf(String question, String goldSql) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql(goldSql);
        return c;
    }

    private static EvalCaseRequest.ToolLimit toolLimit(String tool, int max) {
        EvalCaseRequest.ToolLimit l = new EvalCaseRequest.ToolLimit();
        l.setToolName(tool);
        l.setMaxCount(max);
        return l;
    }

    private static Map<String, Object> entry(String question, String goldSql) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("inputQuestion", question);
        m.put("goldSql", goldSql);
        return m;
    }

    private Map<String, Object> parse(String file) throws Exception {
        return objectMapper.readValue(file, new TypeReference<Map<String, Object>>() {});
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> evalCasesOf(String file) throws Exception {
        return (List<Map<String, Object>>) parse(file).get("evalCases");
    }

    private Map<String, Map<String, String>> fieldsByQuestion(Long versionId) {
        return evalCaseVersionService.snapshotForDiff(versionId).values().stream()
                .collect(Collectors.toMap(EvalCaseVersionService.CaseSnapshot::question,
                        EvalCaseVersionService.CaseSnapshot::fields));
    }

    private Map<String, String> goldByQuestion(Long versionId) {
        return evalCrudService.getEvalCases(universeId, versionId).get(0).getTests().stream()
                .collect(Collectors.toMap(EvalCaseItem::getInputQuestion, EvalCaseItem::getGoldSql));
    }

    private List<String> questionsOn(Long versionId) {
        return evalCaseVersionService.snapshotForDiff(versionId).values().stream()
                .map(EvalCaseVersionService.CaseSnapshot::question).toList();
    }

    private EvalCase rowOf(Long versionId, String question) {
        Integer id = evalCrudService.getEvalCases(universeId, versionId).get(0).getTests().stream()
                .filter(t -> question.equals(t.getInputQuestion())).findFirst().orElseThrow().getId();
        return evalCaseRepository.findById(id).orElseThrow();
    }
}
