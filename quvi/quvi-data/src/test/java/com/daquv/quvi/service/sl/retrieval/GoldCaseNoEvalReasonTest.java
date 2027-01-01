package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticIdentityHelper.TableIndex;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader.CandidateDiag;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader.GoldSqlFacts;
import com.daquv.quvi.service.sl.retrieval.GoldCaseLoader.Classified;
import com.daquv.quvi.service.sl.retrieval.GoldCaseLoader.InputDiag;
import com.daquv.quvi.service.sl.retrieval.GoldCaseLoader.TableExtractionDiag;

/**
 * Purpose: refactor-safety — gold test 행 분류(재료 → gold case·사유별 카운터)와 카운터에서 운영자에게
 *          보이는 "평가 불가 사유"·"가져오기 거절" 문구를 고르는 규칙의 입출력. 사유가 틀려도 예외가 없어 운영자가 엉뚱한
 *          원인을 쫓게 되므로, 우세 버킷 선택과 동률 처리를 협력자 없이 잠근다.
 */
class GoldCaseNoEvalReasonTest {

    @Test
    @DisplayName("분류: text 행 없음·질문 blank·goldSql blank 는 input 카운터, 이후는 semantic table 버킷으로 갈린다")
    void classifySplitsRowsIntoBuckets() {
        TableIndex tables = SemanticIdentityHelper.tableIndex(List.of(table(100L, "orders", "T_ORDERS")));
        List<EvalCase> tests = List.of(test(1), test(2), test(3), test(4), test(5), test(6), test(7), test(8));
        Map<String, Map<String, String>> text = Map.of(
                "2", Map.of("goldSql", "select 1"),
                "3", Map.of("inputQuestion", "q3"),
                "4", Map.of("inputQuestion", "q4", "goldSql", "select 4"),
                "5", Map.of("inputQuestion", "q5", "goldSql", "select 5"),
                "6", Map.of("inputQuestion", "q6", "goldSql", "select 6"),
                "7", Map.of("inputQuestion", "q7", "goldSql", "select 7"),
                "8", Map.of("inputQuestion", "q8", "goldSql", "select 8"));
        Map<Long, Set<Long>> expectedExpr = Map.of(4L, Set.of(9L));
        Map<Long, GoldSqlFacts> facts = Map.of(
                // 5 는 batch 응답에 없음 = 분석 실패
                6L, new GoldSqlFacts(List.of(), "syntax error"),
                7L, new GoldSqlFacts(List.of(), null),
                8L, new GoldSqlFacts(List.of("other"), null),
                4L, new GoldSqlFacts(List.of("t_orders"), null));

        Classified c = GoldCaseLoader.classify(tests, text, expectedExpr, facts, tables, Set.of());

        assertThat(c.inputDiag().noTextRow).isEqualTo(1);
        assertThat(c.inputDiag().sampleNoTextIds).containsExactly("1");
        assertThat(c.inputDiag().blankQuestion).isEqualTo(1);
        assertThat(c.inputDiag().blankGoldSql).isEqualTo(1);
        assertThat(c.inputDiag().usable).isEqualTo(5);
        assertThat(c.expressionCases()).containsExactly(new GoldCase(4L, "q4", Set.of(9L)));
        assertThat(c.tableCases()).containsExactly(new GoldCase(4L, "q4", Set.of(100L)));
        TableExtractionDiag d = c.tableDiag();
        assertThat(d.matched).isEqualTo(1);
        assertThat(d.analyzeError).isEqualTo(1);
        assertThat(d.parseInvalid).isEqualTo(1);
        assertThat(d.sampleParseErrors).containsExactly("syntax error");
        assertThat(d.noTables).isEqualTo(1);
        assertThat(d.nameMismatch).isEqualTo(1);
        assertThat(d.sampleUnmatchedTables).containsExactly("other");
    }

    @Test
    @DisplayName("분류: 물리명이 semantic table 여럿에 걸리면 기대 table 로 넣지 않고 표시를 붙여 불일치로 센다")
    void ambiguousPhysicalNameIsNotMatched() {
        TableIndex tables = SemanticIdentityHelper.tableIndex(List.of(
                table(100L, "orders_a", "T_ORDERS"), table(200L, "orders_b", "T_ORDERS")));

        Classified c = GoldCaseLoader.classify(List.of(test(1)),
                Map.of("1", Map.of("inputQuestion", "q", "goldSql", "select 1")),
                Map.of(), Map.of(1L, new GoldSqlFacts(List.of("t_orders"), null)), tables, Set.of());

        assertThat(c.tableCases()).isEmpty();
        assertThat(c.tableDiag().nameMismatch).isEqualTo(1);
        assertThat(c.tableDiag().sampleUnmatchedTables).containsExactly("t_orders(동명 테이블 여럿)");
    }

    @Test
    @DisplayName("input 사유: text 행 없음이 동률 이상이면 연결 불일치 문구, 아니면 질문 → goldSql 순")
    void inputReasonPicksDominantBucket() {
        InputDiag noText = inputDiag(2, 2, 2);
        noText.sampleNoTextIds.add("7");
        assertThat(GoldCaseLoader.buildInputNoEvalReason(3L, 6, noText))
                .isEqualTo("universeId=3 의 Eval Case 6개가 text_store 에 질문/gold 행 없음 — 이 SL Version 의 연결이"
                        + " gold 등록 연결과 다를 수 있음 (예: evalCaseId [7])");
        assertThat(GoldCaseLoader.buildInputNoEvalReason(3L, 4, inputDiag(1, 0, 0)))
                .endsWith("다를 수 있음");
        assertThat(GoldCaseLoader.buildInputNoEvalReason(3L, 5, inputDiag(1, 2, 2)))
                .isEqualTo("질문(inputQuestion)이 비어 있는 case (2/5)");
        assertThat(GoldCaseLoader.buildInputNoEvalReason(3L, 5, inputDiag(1, 1, 3)))
                .isEqualTo("goldSql 이 비어 있는 case (3/5)");
        assertThat(GoldCaseLoader.buildInputNoEvalReason(3L, 0, inputDiag(0, 0, 0)))
                .isEqualTo("gold SQL 에서 expected 추출 불가");
    }

    @Test
    @DisplayName("semantic table 사유: 분석 실패 → parse 실패 → 이름 불일치 → 테이블 0 순으로 동률을 가른다")
    void tableReasonPicksDominantBucket() {
        assertThat(GoldCaseLoader.buildNoEvalReason(tableDiag(2, 2, 2, 2), 8, List.of()))
                .isEqualTo("분석 실패 (2/8) — quvi 로그의 ExpressionEvalCaseLabelLoader chunk 실패 항목 확인");

        TableExtractionDiag parse = tableDiag(1, 3, 3, 3);
        parse.sampleParseErrors.add("first error");
        parse.sampleParseErrors.add("second error");
        assertThat(GoldCaseLoader.buildNoEvalReason(parse, 10, List.of()))
                .isEqualTo("gold SQL parse 실패 — dialect 확인 (3/10) — first error");
        assertThat(GoldCaseLoader.buildNoEvalReason(tableDiag(0, 1, 0, 0), 1, List.of()))
                .isEqualTo("gold SQL parse 실패 — dialect 확인 (1/1)");

        assertThat(GoldCaseLoader.buildNoEvalReason(tableDiag(0, 0, 2, 2), 4, List.of("a", "b")))
                .isEqualTo("테이블명이 등록된 Semantic Table 과 불일치 (2/4) [a, b]");
        assertThat(GoldCaseLoader.buildNoEvalReason(tableDiag(0, 0, 3, 2), 5, List.of()))
                .isEqualTo("gold SQL 에서 테이블 추출 0 (3/5)");
        assertThat(GoldCaseLoader.buildNoEvalReason(tableDiag(0, 0, 0, 0), 0, List.of()))
                .isEqualTo("gold SQL 에서 expected table 추출 불가");
    }

    @Test
    @DisplayName("expression 사유: 매칭이 있으면 없음, 라벨 build 실패·후보 0·전부 parse 실패·일부 parse 실패·구조 불일치를 가른다")
    void expressionReasonSeparatesCandidateFailureFromGoldMismatch() {
        assertThat(GoldCaseLoader.expressionNoEvalReason("oracle", 3, 1, Optional.empty())).isNull();
        assertThat(GoldCaseLoader.expressionNoEvalReason("oracle", 3, 1,
                Optional.of(new CandidateDiag(4, List.of(1L))))).isNull();

        assertThat(GoldCaseLoader.expressionNoEvalReason("oracle", 3, 0, Optional.empty()))
                .startsWith("expression 라벨 build 실패");
        assertThat(GoldCaseLoader.expressionNoEvalReason("oracle", 3, 0,
                Optional.of(new CandidateDiag(0, List.of()))))
                .isEqualTo("이 SL Version 에 expression 이 없음");
        assertThat(GoldCaseLoader.expressionNoEvalReason("oracle", 3, 0,
                Optional.of(new CandidateDiag(2, List.of(5L, 6L)))))
                .isEqualTo("expression body 를 파싱하지 못해 후보 전부 제외 (2/2) — expr 문법 / dialect=oracle 확인"
                        + " (예: expressionId [5, 6])");
        assertThat(GoldCaseLoader.expressionNoEvalReason("oracle", 3, 0,
                Optional.of(new CandidateDiag(4, List.of(5L)))))
                .isEqualTo("gold SQL 과 매칭된 expression 0건 — expression 4개 중 1개는 body parse 실패로"
                        + " 후보에서 제외 (예: expressionId [5])");
        assertThat(GoldCaseLoader.expressionNoEvalReason("oracle", 3, 0,
                Optional.of(new CandidateDiag(4, List.of()))))
                .isEqualTo("gold SQL 과 구조가 일치하는 expression 0건 (expression 4개 · 평가 대상 gold 3개)"
                        + " — expr 본문이 gold SQL 에 그대로 쓰이지 않았을 수 있음");
    }

    @Test
    @DisplayName("가져오기 거절: 건수 비율·로그 위치 대신 고칠 자리를 말하고, 맞추지 못한 테이블 이름은 싣는다")
    void importReasonSaysWhatToFix() {
        InputDiag usable = inputDiag(0, 0, 0);
        usable.usable = 2;
        assertThat(GoldCaseLoader.buildNoImportReason(usable, tableDiag(0, 0, 0, 2), List.of("orders", "stock")))
                .isEqualTo("가져올 수 있는 Eval Case 가 없습니다 — Gold SQL 이 읽은 테이블을 이 Version 의 Semantic Table 과"
                        + " 맞추지 못했습니다 (orders, stock). 그 테이블을 Semantic Table 로 등록하거나 Eval Case 의 Gold SQL 을 고치세요");
        assertThat(GoldCaseLoader.buildNoImportReason(usable, tableDiag(0, 2, 0, 1), List.of("orders")))
                .isEqualTo("가져올 수 있는 Eval Case 가 없습니다 — Gold SQL 을 읽지 못했습니다. Eval Case 의 Gold SQL 이"
                        + " 이 Universe 의 DB 문법에 맞는지 확인하세요");
        TableExtractionDiag hidden = tableDiag(0, 0, 0, 0);
        hidden.hiddenTableCases.add(1L);
        assertThat(GoldCaseLoader.buildNoImportReason(usable, hidden, List.of()))
                .endsWith("그 Semantic Table 의 Semantic Column 을 보이게 하세요");
        // input 단계에서 막히면 semantic table 버킷은 비어 있다 — 질문·Gold SQL 이 없는 것이 먼저다
        assertThat(GoldCaseLoader.buildNoImportReason(inputDiag(1, 2, 0), tableDiag(0, 0, 0, 0), List.of()))
                .isEqualTo("가져올 수 있는 Eval Case 가 없습니다 — 질문과 Gold SQL 을 함께 가진 Eval Case 가 없습니다."
                        + " Eval Case 에 질문과 Gold SQL 을 적으세요");
    }

    private static EvalCase test(int id) {
        return EvalCase.builder().id(id).universeId(1L).build();
    }

    private static SemanticTable table(Long id, String name, String tableName) {
        SemanticTable t = SemanticTable.builder().name(name).tableName(tableName).build();
        ReflectionTestUtils.setField(t, "tableId", id);
        return t;
    }

    private static InputDiag inputDiag(int noTextRow, int blankQuestion, int blankGoldSql) {
        InputDiag d = new InputDiag();
        d.noTextRow = noTextRow;
        d.blankQuestion = blankQuestion;
        d.blankGoldSql = blankGoldSql;
        return d;
    }

    private static TableExtractionDiag tableDiag(int analyzeError, int parseInvalid, int noTables,
                                                 int nameMismatch) {
        TableExtractionDiag d = new TableExtractionDiag();
        d.analyzeError = analyzeError;
        d.parseInvalid = parseInvalid;
        d.noTables = noTables;
        d.nameMismatch = nameMismatch;
        return d;
    }
}
