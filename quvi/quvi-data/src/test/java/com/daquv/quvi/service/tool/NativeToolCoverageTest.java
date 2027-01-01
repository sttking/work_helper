package com.daquv.quvi.service.tool;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 어느 내장 도구 이름과도 맞지 않아도 seed manifest 가 선언한 이름은 표기와 상관없이
 * 처리되는 도구로 보고, 둘 다에 없는 이름만 미처리로 지목한다.
 */
class NativeToolCoverageTest {

    private final NativeToolCoverage coverage = new NativeToolCoverage(List.of("SeededOnlyTool"));

    @Test
    void nameOnlyTheSeedDeclares_isHandled_inAnySpelling() {
        assertThat(coverage.isUnhandled("SeededOnlyTool")).isFalse();
        assertThat(coverage.isUnhandled("seededonlytool")).isFalse();
    }

    @Test
    void builtInName_isHandled_evenWhenTheSeedDoesNotDeclareIt() {
        assertThat(new NativeToolCoverage(List.of()).isUnhandled("listtables")).isFalse();
    }

    @Test
    void nameNeitherBuiltInNorSeeded_isUnhandled() {
        assertThat(coverage.isUnhandled("OperatorMadeTool")).isTrue();
        assertThat(coverage.unhandledAmong(List.of("OperatorMadeTool", "SeededOnlyTool", "ListTables")))
                .containsExactly("OperatorMadeTool");
    }
}
