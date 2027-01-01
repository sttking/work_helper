package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Explode;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.UnpivotItem;
import com.daquv.quvi.service.pipeline.RecordTransformer.ChildRow;
import com.daquv.quvi.service.pipeline.RecordTransformer.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — one record becomes several rows of a child table without a call per row: an unpivot child turns the
 * listed fields into (name constant, value) rows, an explode child splits one text into one row per piece; a row the
 * child's row filter does not hold for is left out, a distinct child keeps the first of equal rows, the child's columns
 * read the parent's fields beside the made ones, and each row carries its place in the list.
 * Rule: DP-I26
 */
class PipelineFanOutTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static Column text(String name, String path) {
        return Column.of(name, NeutralType.TEXT, 100, null, null, path, null);
    }

    private static Column computed(String name, NeutralType type, String expression) {
        return new Column(name, type, type == NeutralType.TEXT ? 100 : null, null, null, null, null, null, null, null,
                expression);
    }

    private static Page transform(Child child, String body) {
        return new RecordTransformer(JSON, List.of(text("id", "id")), List.of("id"), RecordTransformer.flatten(List.of(child)),
                null, null, false, false).httpPage(body, 1);
    }

    @Test
    void anUnpivotChildTurnsListedFieldsIntoNameAndValueRowsAndLeavesOutNullValues() {
        Child depth = new Child(null, "soil_temp", List.of(
                text("stn_id", "stn"), Column.of("depth_cm", NeutralType.INTEGER, null, null, null, "_name", null),
                Column.of("temp", NeutralType.DECIMAL, null, 6, 2, "_value", null)),
                null, List.of(new UnpivotItem("5", "m005Te"), new UnpivotItem("10", "m01Te"), new UnpivotItem("20", "m02Te")),
                null, "_value IS NOT NULL", null);

        Page page = transform(depth, "[{\"id\":\"a\",\"stn\":\"108\",\"m005Te\":3.5,\"m01Te\":null,\"m02Te\":\"4.25\"}]");

        assertThat(page.bad()).isEmpty();
        List<ChildRow> rows = page.records().get(0).children();
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).values()).containsExactly("108", 5, new java.math.BigDecimal("3.50"));
        assertThat(rows.get(1).values()).containsExactly("108", 20, new java.math.BigDecimal("4.25"));
        // the place is the item's place in the list, so a left-out row leaves a gap rather than renumbering
        assertThat(rows.get(0).positions()).containsExactly(0);
        assertThat(rows.get(1).positions()).containsExactly(2);
    }

    @Test
    void anExplodeChildSplitsTextTrimsAppliesExpressionsAndKeepsOneRowPerEqualValue() {
        Child illness = new Child(null, "illness", List.of(
                computed("name", NeutralType.TEXT, "TRIM(SUBSTRING(_piece, 11))")),
                null, null, new Explode("illName", ","), null, true);

        Page page = transform(illness, "[{\"id\":\"a\",\"illName\":\"2020.01.02 foot, 2020.03.04 foot ,, 2021.05.06 cough\"},"
                + "{\"id\":\"b\",\"illName\":null},{\"id\":\"c\",\"illName\":\"  \"}]");

        assertThat(page.bad()).isEmpty();
        List<ChildRow> rows = page.records().get(0).children();
        assertThat(rows).extracting(r -> r.values()[0]).containsExactly("foot", "cough");
        assertThat(rows).extracting(r -> r.positions()[0]).containsExactly(0, 3);
        assertThat(page.records().get(1).children()).isEmpty();
        assertThat(page.records().get(2).children()).isEmpty();
    }

    @Test
    void anExplodeSeparatorIsTextNotAPattern() {
        Child parts = new Child(null, "part", List.of(text("part", "_piece"),
                Column.of("seq", NeutralType.INTEGER, null, null, null, "_index", null)), null, null,
                new Explode("tags", "|"), null, null);

        Page page = transform(parts, "[{\"id\":\"a\",\"tags\":\"x|y.z||w\"}]");

        assertThat(page.records().get(0).children()).extracting(r -> r.values()[0]).containsExactly("x", "y.z", "w");
        assertThat(page.records().get(0).children()).extracting(r -> r.values()[1]).containsExactly(1, 2, 4);
    }

    @Test
    void aChildRowFilterThatCannotBeEvaluatedQuarantinesTheRecordNamingTheRowFilter() {
        Child depth = new Child(null, "soil_temp", List.of(text("v", "_value")), null,
                List.of(new UnpivotItem("a", "obj")), null, "_value IS NOT NULL AND _value = 'x'", null);

        Page page = transform(depth, "[{\"id\":\"a\",\"obj\":{\"k\":1}}]");

        assertThat(page.records()).isEmpty();
        assertThat(page.bad()).singleElement().satisfies(b -> assertThat(b.column()).isEqualTo(RecordTransformer.ROW_FILTER));
    }
}
