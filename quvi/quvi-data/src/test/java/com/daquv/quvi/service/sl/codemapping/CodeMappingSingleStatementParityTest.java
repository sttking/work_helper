package com.daquv.quvi.service.sl.codemapping;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Purpose: refactor-safety — 계보 홉이 생겨도 <b>문장이 하나뿐인 질의의 판정은 옛것과 같다.</b>
 *
 * <p>federation 이 아닌 질의에는 적재가 없어 홉이 늘 비어 있다. 그런데도 판정이 달라지면 그건 새
 * 기능이 아니라 회귀다 — 오늘 도는 질의 대부분이 그 경로다.
 *
 * <p>홉의 <b>차례</b>도 같이 잠근다: alias trace 가 이미 답을 찾았으면 계보는 그것을 뒤집지 못한다.
 * 뒤집을 수 있으면 조립 문장이 고른 적재표의 계보로 옮긴 답을 이름이 같은 다른 적재의 계보가 덮는다.
 *
 * Rule: CM-I19
 */
class CodeMappingSingleStatementParityTest {

    private static final Set<String> KEYS = Set.of("bank_code", "acct_dv");

    @Test
    void directMatch_isUnchangedWithoutLineage() {
        Map<String, String> hit = CodeMappingKeyResolver.resolve(
                List.of("BANK_CODE"), KEYS, Map.of(), null, null);

        assertThat(hit).containsEntry("BANK_CODE", "bank_code");
    }

    @Test
    void aliasTraceMatch_isUnchangedWithoutLineage() {
        Map<String, String> hit = CodeMappingKeyResolver.resolve(
                List.of("은행"), KEYS, Map.of("은행", "bank_code"), null, null);

        assertThat(hit).containsEntry("은행", "bank_code");
    }

    @Test
    void unknownColumn_staysUnmatched() {
        Map<String, String> hit = CodeMappingKeyResolver.resolve(
                List.of("총액"), KEYS, Map.of(), null, null);

        assertThat(hit).isEmpty();
    }

    /** 옛 4-인자 진입점과 계보 없는 5-인자 진입점이 같은 답을 낸다. */
    @Test
    void legacyEntryPointAndNullLineage_agree() {
        List<String> columns = List.of("BANK_CODE", "은행", "총액");
        Map<String, String> trace = Map.of("은행", "bank_code");

        assertThat(CodeMappingKeyResolver.resolve(columns, KEYS, trace, null))
                .isEqualTo(CodeMappingKeyResolver.resolve(columns, KEYS, trace, null, null));
    }

    /** 계보는 되짚지 못한 컬럼에만 개입한다 — 되짚기가 찾은 답을 덮지 않는다. */
    @Test
    void lineageDoesNotOverrideATracedMatch() {
        CodeMappingKeyResolver.LineageHop misleading = (loadName, column) -> "acct_dv";

        Map<String, String> hit = CodeMappingKeyResolver.resolve(
                List.of("은행"), KEYS, Map.of("은행", "bank_code"), null, misleading);

        assertThat(hit).containsEntry("은행", "bank_code");
    }
}
