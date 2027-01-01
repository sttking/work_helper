package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.QueryableTables;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader.GoldSqlFacts;
import com.daquv.quvi.service.sl.retrieval.GoldCaseLoader.Classified;

/**
 * Purpose: invariant — a semantic table with no INCLUDED semantic column is absent from querying: it is not in the
 * semantic table retrieval corpus, and an Eval Case whose Gold SQL reads it is no gold case of either domain, kept aside
 * so what was made from it before can be taken out. A table with any INCLUDED column stays.
 *
 * Rule: SL-I73
 */
class TableWithNoIncludedColumnIsAbsentFromQueryingTest {

    private static final long VERSION = 1L;

    private final SemanticTableRepository tables = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columns = mock(SemanticColumnRepository.class);

    @Test
    void aTableWhoseColumnsAreAllExcludedOrDeprecatedOrNoneIsNotInTheRetrievalCorpus() {
        when(tables.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(
                table(1L, "SALES"), table(2L, "ORDERS"), table(3L, "STOCK"), table(4L, "EMPTY")));
        when(columns.findByVersionIdOrderByNameAsc(VERSION)).thenReturn(List.of(
                column(1L, ColumnVisibility.INCLUDED),
                column(2L, ColumnVisibility.EXCLUDED), column(2L, ColumnVisibility.INCLUDED),
                column(3L, ColumnVisibility.EXCLUDED), column(3L, ColumnVisibility.DEPRECATED)));
        RetrievalConfigService config = mock(RetrievalConfigService.class);
        when(config.resolveAll(VERSION, RetrievalDomain.TABLE)).thenReturn(Map.of());

        TableRetriever corpus = new TableRetrieverLoader(new QueryableTables(tables, columns), config).load(VERSION);

        assertThat(corpus.entries()).extracting(TableRetriever.Entry::name).containsExactly("SALES", "ORDERS");
    }

    @Test
    void anEvalCaseWhoseGoldSqlReadsSuchATableIsNoGoldCaseAndIsKeptAside() {
        SemanticIdentityHelper.TableIndex index = SemanticIdentityHelper.tableIndex(List.of(
                table(1L, "SALES"), table(3L, "STOCK")));

        Classified c = GoldCaseLoader.classify(List.of(test(1), test(2)),
                Map.of("1", Map.of("inputQuestion", "sales", "goldSql", "select 1"),
                        "2", Map.of("inputQuestion", "stock", "goldSql", "select 2")),
                Map.of(1L, Set.of(10L), 2L, Set.of(20L)), Map.of(1L, new GoldSqlFacts(List.of("SALES"), null),
                        2L, new GoldSqlFacts(List.of("SALES", "STOCK"), null)),
                index, Set.of(3L));

        assertThat(c.tableCases()).containsExactly(new GoldCase(1L, "sales", Set.of(1L)));
        assertThat(c.expressionCases()).containsExactly(new GoldCase(1L, "sales", Set.of(10L)));
        assertThat(c.tableDiag().hiddenTableCases).containsExactly(2L);
        assertThat(c.tableDiag().nameMismatch).isZero();
    }

    private static SemanticTable table(long id, String name) {
        SemanticTable t = SemanticTable.builder().versionId(VERSION).name(name).tableName(name).build();
        ReflectionTestUtils.setField(t, "tableId", id);
        return t;
    }

    private static SemanticColumn column(long tableId, ColumnVisibility visibility) {
        return SemanticColumn.builder().versionId(VERSION).tableId(tableId).name("c").visibility(visibility).build();
    }

    private static EvalCase test(int id) {
        return EvalCase.builder().id(id).universeId(1L).build();
    }
}
