package com.daquv.quvi.service.eval.casefile;

import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest.ToolLimit;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.service.eval.casefile.EvalCaseSheetFormat.FormOptions;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 케이스 반입·반출:
 *          "반출 파일은 그대로 재반입할 수 있고, 반입 포맷이 표현할 수 있는 값은 반출도 표현한다",
 *          "전부 아는 이름이면 헤더 모드, 전부 모르는 이름이면 위치 모드, 섞이면 반입을 거부한다",
 *          "JSON 은 시트와 같은 이름 집합을 쓰고(반출 DTO·CSV 헤더 이름도 받는다) 모르는 이름은
 *          시트와 같이 거부한다",
 *          "케이스별 셀 값이 있으면 그것이, 없거나 빈 칸이면 폼 일괄 값이 적용된다",
 *          "선언 가능한 종류는 PRODUCES_SQL/ASKS_CLARIFICATION 둘이고 그 밖의 값은 거부된다 …
 *          goldSql 은 PRODUCES_SQL 만 필수이고 ASKS_CLARIFICATION 기대 턴은 빈 칸인 것이 정상",
 *          "위치 모드는 옛 파일을 예전 그대로 읽을 뿐 기대 종류·케이스별 옵션을 나르지 않는다".
 *
 * Rule: TI-A15, TI-A16, TI-I36, TI-I36b, TI-I37, TI-I38, TI-I40, TI-I94, TI-A104
 */
public class EvalCaseSheetFormatTest {

    // ── 옛 이름 ──

    /** Agent Test 시절에 반출한 파일은 Eval Profile 열이 testProfile 이다 — 고객이 쥔 파일이라 계속 읽는다. 반출은 evalProfile 만 쓴다. */
    @Test
    public void aFileExportedUnderTheFormerProfileColumnNameIsReadAsEvalProfile() {
        List<String> header = List.of("question", "goldSql", "testProfile");

        Map<String, Integer> cols = EvalCaseSheetFormat.detectColumns(header);

        assertThat(cols).containsKey("evalprofile").doesNotContainKey("testprofile");
        EvalCaseRequest row = EvalCaseSheetFormat.readRow(cols, List.of("q", "SELECT 1", "viewer-a"), new FormOptions(true, true, true, 0.0));
        assertThat(row.getEvalProfile()).isEqualTo("viewer-a");
        assertThat(EvalCaseSheetFormat.readJsonCase(
                Map.of("question", "q", "goldSql", "SELECT 1", "testProfile", "viewer-b"), new FormOptions(true, true, true, 0.0))
                .getEvalProfile()).isEqualTo("viewer-b");
    }

    // ── 헤더 인식 ──

    @Test
    public void detectColumns_returnsNull_whenFirstRowIsNotHeader() {
        // Given — 헤더 없이 데이터로 시작하는 기존 파일
        List<String> firstRow = List.of("매출 알려줘", "SELECT 1");

        // When
        Map<String, Integer> cols = EvalCaseSheetFormat.detectColumns(firstRow);

        // Then — null = 위치 모드 폴백(기존 동작 유지)
        assertThat(cols).isNull();
    }

    @Test
    public void detectColumns_returnsNull_whenExtraHeadersAreAllUnrecognized() {
        // Given — 헤더 이름이 장식이던 기존 파일. q1/g1 은 후속 턴 열 쌍이어야 한다.
        List<String> header = List.of("question", "goldSql", "q1", "g1");

        // When
        Map<String, Integer> cols = EvalCaseSheetFormat.detectColumns(header);

        // Then — 위치 모드로 폴백해야 후속 턴이 살아남는다
        assertThat(cols).isNull();
    }

    /** 옛 2열 반출 헤더 뒤 이름 없는 열에 이어 쓴 후속 턴 쌍은 위치 모드로 읽혀 살아남는다 — 헤더 모드는 이를 조용히 버린다. */
    @Test
    public void detectColumns_returnsNull_whenOnlyQuestionAndGoldSqlAreNamed() {
        assertThat(EvalCaseSheetFormat.detectColumns(List.of("question", "goldSql"))).isNull();
        assertThat(EvalCaseSheetFormat.detectColumns(List.of("question", "goldSql", "", ""))).isNull();
    }

    /** 헤더 모드가 읽지 않는 번호 열(question1·goldSql1)은 아는 이름이 아니다 — 후속 턴을 에러 없이 잃는 헤더 모드로 가지 않는다. */
    @Test
    public void detectColumns_numberedNamesHeaderModeNeverReads_areNotKnownNames() {
        assertThat(EvalCaseSheetFormat.detectColumns(List.of("question", "goldSql", "question1", "goldSql1"))).isNull();
        assertThatThrownBy(() -> EvalCaseSheetFormat.detectColumns(
                List.of("question", "goldSql", "tolerance", "outcomeType1")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("outcomeType1");
        // 후속 턴의 기대 종류는 같은 번호의 질문 열과 함께일 때만 읽힌다
        assertThatThrownBy(() -> EvalCaseSheetFormat.detectColumns(
                List.of("question", "goldSql", "question2", "goldSql2", "outcomeType3")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("outcomeType3");
        assertThat(EvalCaseSheetFormat.detectColumns(
                List.of("question", "goldSql", "question2", "goldSql2", "outcomeType2"))).isNotNull();
    }

    @Test
    public void readJsonCase_rejectsNumberedFieldsHeaderModeNeverReads() {
        assertThatThrownBy(() -> EvalCaseSheetFormat.readJsonCase(
                Map.of("question", "q", "goldSql", "SELECT 1", "question1", "q1"), FormOptions.NONE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("question1");
    }

    @Test
    public void detectColumns_throws_whenKnownAndUnknownHeadersAreMixed() {
        // Given — tolerance 는 알고 tolerence 는 모른다 = 오타 의심
        List<String> header = List.of("question", "goldSql", "tolerance", "tolerence");

        // When / Then — 조용히 한쪽 모드로 떨어지지 않고 명시적으로 알린다
        assertThatThrownBy(() -> EvalCaseSheetFormat.detectColumns(header))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tolerence");
    }

    @Test
    public void detectColumns_ignoresCaseSpacingAndUnderscore() {
        // Given
        List<String> header = List.of(" Question ", "Gold_SQL", "TOLERANCE");

        // When
        Map<String, Integer> cols = EvalCaseSheetFormat.detectColumns(header);

        // Then
        assertThat(cols).isNotNull();
        assertThat(cols).containsEntry("tolerance", 2);
    }

    // ── export → import 왕복 ──

    @Test
    public void buildRow_thenReadRow_roundTripsMultiTurnAndPerCaseOptions() {
        // Given — 멀티턴 + 케이스별 옵션이 전부 채워진 케이스
        EvalCaseItem item = EvalCaseItem.builder()
                .inputQuestion("올해 매출 알려줘")
                .goldSql("SELECT sum(amt)\nFROM sales\nWHERE yr = 2026")
                .altGoldSqls(List.of(new AltGoldSql("SELECT sum(amount) FROM sales WHERE year = 2026", "회계연도 대신 달력연도")))
                .conditionCols(List.of(1, 3))
                .ignoreRowOrder(false)
                .ignoreColumnOrder(true)
                .allowExtraColumn(false)
                .allowWiderRange(true)
                .tolerance(0.05)
                .maxNl2sqlTimeMs(30000L)
                .maxSqlExecTimeMs(5000L)
                .maxTotalToolCalls(12)
                .toolLimits(List.of(new ToolLimit("get_schema", 3)))
                .description("분기 마감 리허설용, 쉼표·따옴표\" 포함")
                .evalProfile("teacher_a")
                .passLevel("medium")
                .evalSplit("heldOut")
                .effectiveEvalSplit("heldOut")
                .followUpTurns(List.of(
                        new FollowUpTurn("작년은?", "SELECT sum(amt) FROM sales WHERE yr = 2025", (OutcomeType) null),
                        new FollowUpTurn("그럼 그거는?", null, OutcomeType.ASKS_CLARIFICATION)))
                .build();

        // When — export 가 만든 헤더/행을 그대로 import 가 읽는다
        List<String> header = EvalCaseSheetFormat.buildHeader(List.of(item));
        List<String> row = EvalCaseSheetFormat.buildRow(header, item);
        Map<String, Integer> cols = EvalCaseSheetFormat.detectColumns(header);
        EvalCaseRequest parsed = EvalCaseSheetFormat.readRow(cols, row, new FormOptions(true, true, true, 0.0));

        // Then — turn-0 와 케이스별 옵션이 값 그대로 복원
        assertThat(cols).isNotNull();
        assertThat(parsed.getInputQuestion()).isEqualTo(item.getInputQuestion());
        assertThat(parsed.getGoldSql()).isEqualTo(item.getGoldSql());
        assertThat(parsed.getAltGoldSqls()).isEqualTo(item.getAltGoldSqls());
        assertThat(parsed.getConditionCols()).isEqualTo(item.getConditionCols());
        assertThat(parsed.getIgnoreRowOrder()).isFalse();
        assertThat(parsed.getIgnoreColumnOrder()).isTrue();
        assertThat(parsed.getAllowExtraColumn()).isFalse();
        assertThat(parsed.getAllowWiderRange()).isTrue();
        assertThat(parsed.getTolerance()).isEqualTo(0.05);
        assertThat(parsed.getMaxNl2sqlTimeMs()).isEqualTo(30000L);
        assertThat(parsed.getMaxSqlExecTimeMs()).isEqualTo(5000L);
        assertThat(parsed.getMaxTotalToolCalls()).isEqualTo(12);
        assertThat(parsed.getToolLimits()).hasSize(1);
        assertThat(parsed.getToolLimits().get(0).getToolName()).isEqualTo("get_schema");
        assertThat(parsed.getToolLimits().get(0).getMaxCount()).isEqualTo(3);
        assertThat(parsed.getDescription()).isEqualTo(item.getDescription());
        // Eval Profile 은 이름만 오간다.
        assertThat(parsed.getEvalProfile()).isEqualTo("teacher_a");
        assertThat(parsed.getPassLevel()).isEqualTo("medium");
        assertThat(parsed.getEvalSplit()).isEqualTo("heldOut");

        // Then — 후속 턴은 개수·순서·outcomeType 까지. ASKS_CLARIFICATION 턴은 goldSql 없이 살아남는다.
        assertThat(parsed.getFollowUpTurns()).hasSize(2);
        assertThat(parsed.getFollowUpTurns().get(0).getQuestion()).isEqualTo("작년은?");
        assertThat(parsed.getFollowUpTurns().get(0).getGoldSql())
                .isEqualTo("SELECT sum(amt) FROM sales WHERE yr = 2025");
        assertThat(parsed.getFollowUpTurns().get(0).getOutcomeType()).isNull();
        assertThat(parsed.getFollowUpTurns().get(1).getQuestion()).isEqualTo("그럼 그거는?");
        assertThat(parsed.getFollowUpTurns().get(1).getGoldSql()).isNull();
        assertThat(parsed.getFollowUpTurns().get(1).getOutcomeType()).isEqualTo(OutcomeType.ASKS_CLARIFICATION);
    }

    @Test
    public void buildHeader_omitsColumnsThatNoCaseUses() {
        // Given — 단일 턴 + 평가 옵션만 있는 최소 케이스
        EvalCaseItem item = EvalCaseItem.builder().inputQuestion("매출 알려줘").goldSql("SELECT 1")
                .ignoreRowOrder(true).ignoreColumnOrder(true).allowExtraColumn(true).tolerance(0.0).build();

        // When
        List<String> header = EvalCaseSheetFormat.buildHeader(List.of(item));

        // Then — 값 없는 열(description/max*/toolLimits/후속턴/alt)은 안 나온다
        assertThat(header).containsExactly("question", "goldSql",
                "ignoreRowOrder", "ignoreColumnOrder", "allowExtraColumn", "tolerance");
    }

    /** Pass 단계는 네 단계 이름만 받는다 — 빈 칸은 Pass 단계 없음, 그 밖의 값은 그 행의 오류다. */
    @Test
    public void readRow_passLevel_acceptsOnlyTheFourLevelNames() {
        Map<String, Integer> cols = EvalCaseSheetFormat.detectColumns(List.of("question", "goldSql", "passLevel"));

        assertThat(EvalCaseSheetFormat.readRow(cols, List.of("q", "SELECT 1", " High "), FormOptions.NONE)
                .getPassLevel()).isEqualTo("high");
        assertThat(EvalCaseSheetFormat.readRow(cols, List.of("q", "SELECT 1", ""), FormOptions.NONE)
                .getPassLevel()).isNull();
        assertThatThrownBy(() -> EvalCaseSheetFormat.readRow(cols, List.of("q", "SELECT 1", "fast"), FormOptions.NONE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("passLevel");
        assertThat(EvalCaseSheetFormat.readJsonCase(
                Map.of("question", "q", "goldSql", "SELECT 1", "passLevel", "none"), FormOptions.NONE)
                .getPassLevel()).isEqualTo("none");
    }

    /** Eval 의 쪽은 사람이 정한 값만 나간다 — 자동인 케이스의 실제 쪽을 적으면 다시 들일 때 정한 값으로 굳는다. 빈 칸은 자동이다. */
    @Test
    public void evalSplit_travelsOnlyWhenAPersonSetIt_andAnEmptyCellIsAutomatic() {
        EvalCaseItem automatic = EvalCaseItem.builder().inputQuestion("q").goldSql("SELECT 1")
                .effectiveEvalSplit("heldOut").build();
        assertThat(EvalCaseSheetFormat.buildHeader(List.of(automatic))).doesNotContain("evalSplit");

        Map<String, Integer> cols = EvalCaseSheetFormat.detectColumns(List.of("question", "goldSql", "evalSplit"));
        assertThat(EvalCaseSheetFormat.readRow(cols, List.of("q", "SELECT 1", "train"), FormOptions.NONE)
                .getEvalSplit()).isEqualTo("train");
        assertThat(EvalCaseSheetFormat.readRow(cols, List.of("q", "SELECT 1", ""), FormOptions.NONE)
                .getEvalSplit()).isNull();
        assertThatThrownBy(() -> EvalCaseSheetFormat.readRow(cols, List.of("q", "SELECT 1", "test"), FormOptions.NONE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("evalSplit");
        assertThat(EvalCaseSheetFormat.readJsonCase(
                Map.of("question", "q", "goldSql", "SELECT 1", "evalSplit", "heldOut"), FormOptions.NONE)
                .getEvalSplit()).isEqualTo("heldOut");
    }

    @Test
    public void buildHeader_omitsOutcomeTypeColumn_whenAllTurnsExpectSql() {
        // Given — 전부 SQL 기대인 멀티턴
        EvalCaseItem item = EvalCaseItem.builder().inputQuestion("매출 알려줘").goldSql("SELECT 1")
                .followUpTurns(List.of(new FollowUpTurn("작년은?", "SELECT 2"))).build();

        // When
        List<String> header = EvalCaseSheetFormat.buildHeader(List.of(item));

        // Then — 기존 위치 규약(question,goldSql,question2,goldSql2)과 같은 앞 4열
        assertThat(header.subList(0, 4))
                .containsExactly("question", "goldSql", "question2", "goldSql2");
        assertThat(header).doesNotContain("outcomeType2");
    }

    @Test
    public void buildHeader_readsDeclaredSqlTurnAsUndeclared() {
        // Given — 화면 저작처럼 후속 턴마다 PRODUCES_SQL 을 적어 저장한 멀티턴
        EvalCaseItem item = EvalCaseItem.builder().inputQuestion("매출 알려줘").goldSql("SELECT 1")
                .followUpTurns(List.of(new FollowUpTurn("작년은?", "SELECT 2", OutcomeType.PRODUCES_SQL))).build();

        // When
        List<String> header = EvalCaseSheetFormat.buildHeader(List.of(item));

        // Then — 미선언 턴과 같은 위치 규약 폭
        assertThat(header.subList(0, 4))
                .containsExactly("question", "goldSql", "question2", "goldSql2");
        assertThat(header).doesNotContain("outcomeType2");
    }

    @Test
    public void buildRow_leavesDeclaredSqlTurnBlank_whenAnotherCaseOpensOutcomeColumn() {
        // Given — 같은 턴에 한 케이스는 되묻기, 다른 케이스는 PRODUCES_SQL 을 적어 저장
        EvalCaseItem clarify = EvalCaseItem.builder().inputQuestion("매출 알려줘").goldSql("SELECT 1")
                .followUpTurns(List.of(new FollowUpTurn("그거는?", null, OutcomeType.ASKS_CLARIFICATION))).build();
        EvalCaseItem sql = EvalCaseItem.builder().inputQuestion("비용 알려줘").goldSql("SELECT 3")
                .followUpTurns(List.of(new FollowUpTurn("작년은?", "SELECT 4", OutcomeType.PRODUCES_SQL))).build();

        // When
        List<String> header = EvalCaseSheetFormat.buildHeader(List.of(clarify, sql));
        List<String> row = EvalCaseSheetFormat.buildRow(header, sql);

        // Then — 열은 열리되 SQL 기대 턴의 칸은 비어 JSON 반출이 그 필드를 쓰지 않는다
        assertThat(header).contains("outcomeType2");
        assertThat(row.get(header.indexOf("outcomeType2"))).isEmpty();
    }

    // ── JSON (같은 이름 집합) ──

    @Test
    public void readJsonCase_readsSameNamesAsHeaderRow() {
        // Given — 헤더 모드 행과 같은 (이름 → 값) 짝을 JSON 필드로 준다
        EvalCaseItem item = EvalCaseItem.builder().inputQuestion("올해 매출 알려줘").goldSql("SELECT sum(amt) FROM sales")
                .tolerance(0.05).conditionCols(List.of(1, 3))
                .followUpTurns(List.of(new FollowUpTurn("작년은?", "SELECT 2"))).build();
        List<String> header = EvalCaseSheetFormat.buildHeader(List.of(item));
        List<String> row = EvalCaseSheetFormat.buildRow(header, item);

        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = 0; i < header.size(); i++) {
            fields.put(header.get(i), row.get(i));
        }

        // When — 같은 값을 시트로도 JSON 으로도 읽는다
        EvalCaseRequest fromSheet = EvalCaseSheetFormat.readRow(
                EvalCaseSheetFormat.detectColumns(header), row, FormOptions.NONE);
        EvalCaseRequest fromJson =
                EvalCaseSheetFormat.readJsonCase(fields, FormOptions.NONE);

        // Then — 포맷을 바꿔 되올려도 같은 케이스여야 한다
        assertThat(fromJson.getInputQuestion()).isEqualTo(fromSheet.getInputQuestion());
        assertThat(fromJson.getGoldSql()).isEqualTo(fromSheet.getGoldSql());
        assertThat(fromJson.getTolerance()).isEqualTo(0.05);
        assertThat(fromJson.getConditionCols()).isEqualTo(List.of(1, 3));
        assertThat(fromJson.getFollowUpTurns()).hasSize(1);
        assertThat(fromJson.getFollowUpTurns().get(0).getQuestion()).isEqualTo("작년은?");
    }

    @Test
    public void readJsonCase_acceptsExportDtoAndCsvAliases() {
        // Given — 반출 DTO 이름(inputQuestion) 과 CSV 헤더 이름(sql)
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("inputQuestion", "매출 알려줘");
        fields.put("sql", "SELECT 1");

        // When
        EvalCaseRequest parsed =
                EvalCaseSheetFormat.readJsonCase(fields, FormOptions.NONE);

        // Then
        assertThat(parsed.getInputQuestion()).isEqualTo("매출 알려줘");
        assertThat(parsed.getGoldSql()).isEqualTo("SELECT 1");
    }

    @Test
    public void readJsonCase_throwsOnUnknownFieldName() {
        // Given — tolerance 는 알고 tolerence 는 모른다 = 오타 의심 (헤더와 같은 판정)
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("question", "매출 알려줘");
        fields.put("goldSql", "SELECT 1");
        fields.put("tolerence", "0.5");

        // When / Then — 조용히 무시하면 운영자가 넣었다고 믿는 옵션이 빠진 채 저장된다
        assertThatThrownBy(() -> EvalCaseSheetFormat.readJsonCase(fields, FormOptions.NONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tolerence");
    }

    @Test
    public void readJsonCase_returnsNull_whenQuestionAndGoldSqlAreBlank() {
        // Given — 빈 항목은 시트의 빈 행과 같이 스킵된다
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("question", "");
        fields.put("goldSql", "");

        // When / Then
        assertThat(EvalCaseSheetFormat.readJsonCase(fields, FormOptions.NONE)).isNull();
    }

    // ── 폼 값 폴백 / 검증 ──

    @Test
    public void readRow_usesFormValues_whenOptionCellsAreBlank() {
        // Given — 옵션 열은 있지만 값이 비어있는 행
        List<String> header = List.of("question", "goldSql", "ignoreRowOrder", "tolerance");
        List<String> row = List.of("매출 알려줘", "SELECT 1", "", "");

        // When — 업로드 폼 일괄 값이 폴백으로 들어간다
        EvalCaseRequest parsed = EvalCaseSheetFormat.readRow(
                EvalCaseSheetFormat.detectColumns(header), row, new FormOptions(false, false, false, 0.25));

        // Then
        assertThat(parsed.getIgnoreRowOrder()).isFalse();
        assertThat(parsed.getTolerance()).isEqualTo(0.25);
    }

    // incident 2026-12-23: 업로드 파일의 최대 Tool 호출 수 4294967297 이 거절되지 않고 1 로 저장됐다 (projects#1073).
    @Test
    public void readRow_rejectsNumbersOverTheFieldRange() {
        assertRejected("maxTotalToolCalls", "4294967297", "최대 Tool 호출 수는 2147483647 이하로 입력해주세요.");
        assertRejected("maxNl2sqlTimeMs", "9007199254740992", "최대 NL2SQL 시간은 9007199254740991 이하로 입력해주세요.");
        assertRejected("maxSqlExecTimeMs", "99999999999999999999",
                "최대 SQL 실행 시간은 9007199254740991 이하로 입력해주세요.");
        assertRejected("conditionCols", "0,4294967296", "정답 기준 열의 번호는 2147483647 이하로 입력해주세요.");
        assertRejected("toolLimits", "ExecuteSql:4294967297",
                "Tool 호출 한도의 최대 횟수는 2147483647 이하로 입력해주세요.");
        assertRejected("tolerance", "NaN", "tolerance 값이 숫자가 아닙니다: NaN");
        assertRejected("tolerance", "1e400", "tolerance 값이 숫자가 아닙니다: 1e400");
        assertRejected("maxTotalToolCalls", "1.5", "maxTotalToolCalls 값이 정수가 아닙니다: 1.5");
    }

    /** 등록이 이 두 칸의 음수를 거르지 않으므로, int 를 벗어난 음수를 줄여 넘기면 다른 수로 저장된다. */
    @Test
    public void readRow_rejectsNegativesBelowTheIntRange_whereRegistrationDoesNotCheckTheSign() {
        assertRejected("conditionCols", "-4294967295", "conditionCols 값이 정수 목록이 아닙니다: -4294967295");
        assertRejected("toolLimits", "ExecuteSql:-4294967295",
                "toolLimits 횟수가 정수가 아닙니다: ExecuteSql:-4294967295");
    }

    @Test
    public void readRow_keepsNumbersAtTheEdgeOfTheRange() {
        // 0 이하는 등록이 거절한다 — int 로 줄이다 양수가 되면 거절되지 않고 저장된다.
        assertThat(readOption("maxTotalToolCalls", "2147483647").getMaxTotalToolCalls()).isEqualTo(Integer.MAX_VALUE);
        assertThat(readOption("maxTotalToolCalls", "-4294967295").getMaxTotalToolCalls()).isNegative();
        assertThat(readOption("maxNl2sqlTimeMs", "9007199254740991").getMaxNl2sqlTimeMs()).isEqualTo(9007199254740991L);
    }

    private static EvalCaseRequest readOption(String column, String value) {
        return EvalCaseSheetFormat.readRow(
                EvalCaseSheetFormat.detectColumns(List.of("question", "goldSql", column)),
                List.of("매출 알려줘", "SELECT 1", value), FormOptions.NONE);
    }

    private static void assertRejected(String column, String value, String message) {
        assertThatThrownBy(() -> readOption(column, value))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(message);
    }

    @Test
    public void readRow_leavesOptionsNull_whenBothCellAndFormAreUnset() {
        // Given — 옵션 열이 아예 없는 파일에, 업로드 폼도 "전역 따름"(null)
        List<String> header = List.of("question", "goldSql", "description");
        List<String> row = List.of("매출 알려줘", "SELECT 1", "");

        // When
        EvalCaseRequest parsed = EvalCaseSheetFormat.readRow(
                EvalCaseSheetFormat.detectColumns(header), row, FormOptions.NONE);

        // Then — 기본값으로 승격하지 않는다. NULL 은 "전역 따름" 이라는 값이라, 여기서 값을 박으면
        // 반입한 케이스 전부가 전역 설정에서 영구히 떨어져 나간다.
        assertThat(parsed.getIgnoreRowOrder()).isNull();
        assertThat(parsed.getIgnoreColumnOrder()).isNull();
        assertThat(parsed.getAllowExtraColumn()).isNull();
        assertThat(parsed.getAllowWiderRange()).isNull();
        assertThat(parsed.getTolerance()).isNull();
    }

    @Test
    public void readRow_rejectsSqlExpectingTurnWithoutGoldSql() {
        // Given — outcomeType 미선언(=PRODUCES_SQL) 인데 goldSql 이 빈 후속 턴
        List<String> header = List.of("question", "goldSql", "question2", "goldSql2");
        List<String> row = List.of("매출 알려줘", "SELECT 1", "작년은?", "");

        // When / Then
        assertThatThrownBy(() -> EvalCaseSheetFormat.readRow(
                EvalCaseSheetFormat.detectColumns(header), row, new FormOptions(true, true, true, 0.0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("후속 턴 2");
    }

    @Test
    public void readRow_rejectsActualOnlyOutcomeType() {
        // Given — ERROR 는 actual 전용이라 기대로 선언할 수 없다 (quvi OutcomeType)
        List<String> header = List.of("question", "goldSql", "question2", "goldSql2", "outcomeType2");
        List<String> row = List.of("매출 알려줘", "SELECT 1", "작년은?", "SELECT 2", "ERROR");

        // When / Then
        assertThatThrownBy(() -> EvalCaseSheetFormat.readRow(
                EvalCaseSheetFormat.detectColumns(header), row, new FormOptions(true, true, true, 0.0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outcomeType");
    }

    @Test
    public void readRow_rejectsOutcomeKindsThatAreNotDeclarable() {
        // Given — 반려·무데이터·SQL 없는 직접답변 종류는 선언할 수 없다. 모르는 값은 미선언으로 삼키지 않고 거부한다 —
        //         삼키면 그 턴이 SQL 기대로 바뀐 채 등록되는데 사람은 다른 종류를 넣었다고 믿는다.
        List<String> header = List.of("question", "goldSql", "question2", "goldSql2", "outcomeType2");
        for (String removed : List.of("REFUSES", "NO_DATA", "GROUNDED_IN_NOTE", "UNGROUNDED")) {
            List<String> row = List.of("매출 알려줘", "SELECT 1", "작년 12월 반품은?", "SELECT 2", removed);

            // When / Then
            assertThatThrownBy(() -> EvalCaseSheetFormat.readRow(
                    EvalCaseSheetFormat.detectColumns(header), row, new FormOptions(true, true, true, 0.0)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("outcomeType")
                    .hasMessageContaining(removed);
        }
    }

    @Test
    public void readRow_acceptsClarificationTurn_withBlankGoldSql() {
        // Given — 되물음 기대 턴은 gold 가 없는 것이 정상
        List<String> header = List.of("question", "goldSql", "question2", "goldSql2", "outcomeType2");
        List<String> row = List.of("매출 알려줘", "SELECT 1", "그 지점은?", "", "ASKS_CLARIFICATION");

        // When
        EvalCaseRequest parsed = EvalCaseSheetFormat.readRow(
                EvalCaseSheetFormat.detectColumns(header), row, new FormOptions(true, true, true, 0.0));

        // Then
        assertThat(parsed.getFollowUpTurns()).hasSize(1);
        assertThat(parsed.getFollowUpTurns().get(0).getOutcomeType()).isEqualTo(OutcomeType.ASKS_CLARIFICATION);
        assertThat(parsed.getFollowUpTurns().get(0).getGoldSql()).isNull();
    }

    @Test
    public void readRow_returnsNull_forFullyBlankRow() {
        // Given
        List<String> header = List.of("question", "goldSql", "tolerance");

        // When
        EvalCaseRequest parsed = EvalCaseSheetFormat.readRow(
                EvalCaseSheetFormat.detectColumns(header), List.of("", "", ""), new FormOptions(true, true, true, 0.0));

        // Then — 빈 행은 스킵(오류 아님)
        assertThat(parsed).isNull();
    }

    /** 옛 시트(이유 열 없음)는 그대로 업로드된다 — 이유 의무는 화면 저작에만 걸린다. */
    @Test
    public void readRow_legacySheetWithoutReasonColumn_readsAltGoldWithNullReason() {
        List<String> header = List.of("question", "goldSql", "altGoldSql1");
        Map<String, Integer> cols = EvalCaseSheetFormat.detectColumns(header);
        EvalCaseRequest parsed = EvalCaseSheetFormat.readRow(cols,
                List.of("질문", "SELECT 1", "SELECT 2"), new FormOptions(true, true, true, 0.0));
        assertThat(parsed.getAltGoldSqls()).containsExactly(new AltGoldSql("SELECT 2", null));
    }

    // ── 위치 모드 ──

    @Test
    public void readPositionalRow_pairsColumnsFromCol2AsFollowUpTurns() {
        // Given — turn-0 + 후속 턴 2개(6열)
        List<String> cells = List.of("5월 잔액은?", "SELECT bal FROM t",
                "그 중 상위 3개만", "SELECT bal FROM t ORDER BY bal DESC LIMIT 3",
                "합계는?", "SELECT SUM(bal) FROM t");

        // When
        EvalCaseRequest parsed = EvalCaseSheetFormat.readPositionalRow(cells, FormOptions.NONE);

        // Then — 한 케이스 = 한 대화. 위치 모드는 기대 종류를 못 나르니 후속 턴은 전부 SQL 기대(미선언)다.
        assertThat(parsed.getFollowUpTurns()).hasSize(2);
        assertThat(parsed.getFollowUpTurns().get(0).getQuestion()).isEqualTo("그 중 상위 3개만");
        assertThat(parsed.getFollowUpTurns().get(1).getGoldSql()).isEqualTo("SELECT SUM(bal) FROM t");
        assertThat(parsed.getFollowUpTurns()).allSatisfy(t -> assertThat(t.getOutcomeType()).isNull());
    }

    @Test
    public void readPositionalRow_twoColumnsOnly_isSingleTurn() {
        EvalCaseRequest parsed = EvalCaseSheetFormat.readPositionalRow(List.of("질문", "SELECT 1"), FormOptions.NONE);

        assertThat(parsed.getFollowUpTurns()).isNullOrEmpty();
    }

    @Test
    public void readPositionalRow_appliesFormValuesAsIs_andLeavesTheRestNull() {
        EvalCaseRequest parsed = EvalCaseSheetFormat.readPositionalRow(
                List.of("질문", "SELECT 1"), new FormOptions(true, null, false, 0.25));

        assertThat(parsed.getIgnoreRowOrder()).isTrue();
        assertThat(parsed.getIgnoreColumnOrder()).isNull();
        assertThat(parsed.getAllowExtraColumn()).isFalse();
        assertThat(parsed.getTolerance()).isEqualTo(0.25);
        assertThat(parsed.getAllowWiderRange()).isNull();
    }

    @Test
    public void readPositionalRow_partialFollowUpPair_isRejected() {
        assertThatThrownBy(() -> EvalCaseSheetFormat.readPositionalRow(
                List.of("질문", "SELECT 1", "후속질문", ""), FormOptions.NONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("후속 턴의 질문 또는 goldSql이 비어있습니다.");
    }

    @Test
    public void readPositionalRow_blankBoth_isSkipped_oneSideBlank_isRejected() {
        assertThat(EvalCaseSheetFormat.readPositionalRow(List.of("", ""), FormOptions.NONE)).isNull();
        assertThatThrownBy(() -> EvalCaseSheetFormat.readPositionalRow(List.of("질문", ""), FormOptions.NONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("question 또는 goldSql이 비어있습니다.");
    }
}
