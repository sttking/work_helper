package com.daquv.quvi.agent.tool;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent 도구 결과가 column 을 가리킬 때 table 자리는 model name 이다. wrapping 한 model 의
 * 물리 table 이름은 운영자가 이름 대응 CSV 를 넘기지 않는 한 agent 에 닿지 않는다 — 입력이 물리 이름이어도 그렇다.
 *
 * Rule: SL-I3
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("agent 의 column 참조 — table 자리는 model name")
class ColumnRefResolverTest {

    private static final Long VERSION_ID = 1L;

    @Mock
    private SemanticTableRepository tableRepository;
    @Mock
    private SemanticColumnRepository columnRepository;

    private SemanticTable givenTable(long tableId, String name, String tableName) {
        SemanticTable model = mock(SemanticTable.class);
        when(model.getTableId()).thenReturn(tableId);
        when(model.getName()).thenReturn(name);
        when(model.getTableName()).thenReturn(tableName);
        when(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(VERSION_ID, tableName))
                .thenReturn(List.of(model));
        when(tableRepository.findByVersionIdAndName(VERSION_ID, name)).thenReturn(Optional.of(model));
        return model;
    }

    private final Map<String, List<SemanticColumn>> byColumn = new HashMap<>();
    private final Map<String, List<SemanticColumn>> byName = new HashMap<>();

    private void givenColumn(long tableId, String name, String column) {
        SemanticColumn semanticColumn = mock(SemanticColumn.class);
        when(semanticColumn.getTableId()).thenReturn(tableId);
        when(semanticColumn.getName()).thenReturn(name);
        when(semanticColumn.getColumn()).thenReturn(column);
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(VERSION_ID, tableId, column))
                .thenReturn(Optional.of(semanticColumn));
        byColumn.computeIfAbsent(column, k -> new ArrayList<>()).add(semanticColumn);
        byName.computeIfAbsent(name, k -> new ArrayList<>()).add(semanticColumn);
        when(columnRepository.findAllByVersionIdAndColumnIgnoreCase(VERSION_ID, column))
                .thenReturn(List.copyOf(byColumn.get(column)));
        when(columnRepository.findAllByVersionIdAndName(VERSION_ID, name))
                .thenReturn(List.copyOf(byName.get(name)));
    }

    private ColumnRefResolver.Resolved resolve(String input) {
        return ColumnRefResolver.resolve(tableRepository, columnRepository, VERSION_ID, input);
    }

    @Test
    @DisplayName("물리 table 이름으로 한정한 입력도 model name 으로 돌려준다")
    void physicalQualifierIsShownByTableName() {
        givenTable(10L, "Deposit", "TB_DEPOSIT");
        givenColumn(10L, "newYmd", "NEW_YMD");

        ColumnRefResolver.Resolved resolved = resolve("TB_DEPOSIT.NEW_YMD");

        assertThat(resolved.ok()).isTrue();
        assertThat(resolved.displayName()).isEqualTo("Deposit.newYmd");
    }

    @Test
    @DisplayName("이름만 준 column 도 model name 으로 한정해 돌려준다")
    void bareColumnIsShownByTableName() {
        SemanticTable deposit = givenTable(10L, "Deposit", "TB_DEPOSIT");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(deposit));
        givenColumn(10L, "newYmd", "NEW_YMD");

        assertThat(resolve("NEW_YMD").displayName()).isEqualTo("Deposit.newYmd");
    }

    @Test
    @DisplayName("모호한 column 의 오류는 후보 table 을 model name 으로 늘어놓는다")
    void ambiguityErrorListsTableNames() {
        SemanticTable deposit = givenTable(10L, "Deposit", "TB_DEPOSIT");
        SemanticTable loan = givenTable(20L, "Loan", "TB_LOAN");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(deposit, loan));
        givenColumn(10L, "newYmd", "NEW_YMD");
        givenColumn(20L, "newYmd", "NEW_YMD");

        ColumnRefResolver.Resolved resolved = resolve("NEW_YMD");

        assertThat(resolved.ok()).isFalse();
        assertThat(resolved.error()).contains("[Deposit, Loan]").doesNotContain("TB_DEPOSIT").doesNotContain("TB_LOAN");
    }

    @Test
    @DisplayName("이름만 준 column 은 table 마다 물리 이름을 먼저 보고, 없을 때만 semantic 이름으로 찾는다")
    void bareColumnPrefersPhysicalNamePerTable() {
        SemanticTable deposit = givenTable(10L, "Deposit", "TB_DEPOSIT");
        SemanticTable loan = givenTable(20L, "Loan", "TB_LOAN");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(deposit, loan));
        givenColumn(10L, "amount", "DEP_AMT");
        givenColumn(10L, "depositAmount", "amount");
        givenColumn(20L, "amount", "LOAN_AMT");

        List<ColumnRefResolver.Resolved> matches =
                ColumnRefResolver.everyTable(tableRepository, columnRepository, VERSION_ID, "amount");

        assertThat(matches).extracting(ColumnRefResolver.Resolved::displayName)
                .containsExactly("Deposit.depositAmount", "Loan.amount");
    }
}
