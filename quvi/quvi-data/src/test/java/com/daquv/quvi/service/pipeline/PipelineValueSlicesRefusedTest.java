package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Aggregate;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.AggregateFunction;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SliceKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StreamHttp;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ValuesFrom;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save refuses several slices whose value variables collide, a variable the call places that no slice
 * fills (or a slice's variable the call does not place), a second period slice, a value slice that names both one column
 * and several or an aggregate or condition column the other Stream does not load as it is, and a ring closed through a
 * second slice; several named slices over a pair read from another Stream save.
 * Rule: DP-C3
 */
class PipelineValueSlicesRefusedTest extends PipelineServiceTestBase {

    private static final Slicing MARKETS = new Slicing(SliceKind.VALUES, null, null, List.of("m1", "m2"), null, "market");
    private static final Slicing GRADES = new Slicing(SliceKind.VALUES, null, null, List.of("g1"), null, "grade");

    @Test
    void severalNamedSlicesOverAPairReadFromAnotherStreamSave() {
        String admin = systemAdmin();
        actAs(admin);
        Slicing pair = new Slicing(SliceKind.VALUES, null, null, null, new ValuesFrom("catalog", null,
                List.of("tbl", "cycle"), List.of(new Aggregate(AggregateFunction.MIN, "first_year", "lo")),
                List.of("outcome")));

        assertThatCode(() -> service.save(admin, null, request(catalog(null),
                series("/s/${value.market}/${value.tbl}/${value.cycle}/${value.lo}", MARKETS, pair))))
                .doesNotThrowAnyException();
    }

    @Test
    void slicesWhoseVariablesOrPlacesDoNotMatchAreRefused() {
        String admin = systemAdmin();
        actAs(admin);
        Slicing unnamed = new Slicing(SliceKind.VALUES, null, null, List.of("m1"));
        Slicing otherUnnamed = new Slicing(SliceKind.VALUES, null, null, List.of("g1"));
        List<PipelineSaveRequest> refused = List.of(
                request(catalog(null), series("/s/${value}", unnamed, otherUnnamed)),
                request(catalog(null), series("/s/${value.market}", MARKETS, GRADES)),
                request(catalog(null), series("/s/${value.market}/${value.grade}/${value.other}", MARKETS, GRADES)),
                request(catalog(null), series("/s/${value.market}/${value.grade}",
                        new Slicing(SliceKind.PERIOD, 1, null), new Slicing(SliceKind.PERIOD, 2, null), MARKETS,
                        GRADES)),
                request(catalog(null), series("/s/${value.bad name}", MARKETS)));
        for (PipelineSaveRequest r : refused) {
            assertThatThrownBy(() -> service.save(admin, null, r)).isInstanceOf(BusinessException.class)
                    .hasMessageContaining("series");
        }
    }

    @Test
    void aValueSliceReadingWhatTheOtherStreamDoesNotLoadAsItIsIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        List<PipelineSaveRequest> refused = List.of(
                request(catalog(null), series("/s/${value}", pairFrom("tbl", List.of("cycle"), null, null))),
                request(catalog(null), series("/s/${value.lo}/${value.tbl}", pairFrom(null, List.of("tbl"),
                        List.of(new Aggregate(AggregateFunction.MIN, "missing", "lo")), null))),
                request(catalog(ColumnHandling.NOT_LOADED), series("/s/${value.tbl}/${value.lo}",
                        pairFrom(null, List.of("tbl"), List.of(new Aggregate(AggregateFunction.MIN, "first_year", "lo")),
                                null))),
                request(catalog(null), series("/s/${value.tbl}", pairFrom(null, List.of("tbl"), null,
                        List.of("missing")))),
                request(catalog(null), series("/s/${value.tbl}/${value.tbl}", pairFrom(null, List.of("tbl"),
                        List.of(new Aggregate(AggregateFunction.MAX, "first_year", "tbl")), null))));
        for (PipelineSaveRequest r : refused) {
            assertThatThrownBy(() -> service.save(admin, null, r)).isInstanceOf(BusinessException.class)
                    .hasMessageContaining("series");
        }
    }

    @Test
    void aRingClosedThroughASecondSliceIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        Slicing back = new Slicing(SliceKind.VALUES, null, null, null, new ValuesFrom("series", "tbl"));

        assertThatThrownBy(() -> service.save(admin, null, request(
                new Stream("catalog", SyncMode.FULL_REFRESH_OVERWRITE, new StreamHttp("/c/${value}", null, null, null,
                        null), null, catalogColumns(null), null, null, null, null, null, null, null, null, null,
                        back),
                series("/s/${value.tbl}", pairFrom(null, List.of("tbl"), null, null)))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("고리");
    }

    private static Slicing pairFrom(String column, List<String> columns, List<Aggregate> aggregates,
                                    List<String> filled) {
        return new Slicing(SliceKind.VALUES, null, null, null,
                new ValuesFrom("catalog", column, columns, aggregates, filled));
    }

    private static List<Column> catalogColumns(ColumnHandling handling) {
        return List.of(
                Column.of("tbl", NeutralType.TEXT, 20, null, null, null, null),
                Column.of("cycle", NeutralType.TEXT, 5, null, null, null, null),
                new Column("first_year", NeutralType.TEXT, 4, null, null, null, null, handling, null, null),
                Column.of("outcome", NeutralType.TEXT, 10, null, null, null, null));
    }

    private static Stream catalog(ColumnHandling handling) {
        return new Stream("catalog", SyncMode.FULL_REFRESH_OVERWRITE, null, null, catalogColumns(handling), null, null,
                null, null, null, null, null, null, null, null);
    }

    private static Stream series(String path, Slicing first, Slicing... also) {
        List<Column> columns = List.of(Column.of("tbl", NeutralType.TEXT, 20, null, null, null, null),
                Column.of("amount", NeutralType.TEXT, 10, null, null, null, null));
        return new Stream("series", SyncMode.FULL_REFRESH_OVERWRITE, new StreamHttp(path, null, null, null, null), null,
                columns, null, null, null, null, null, null, null, null, null, first, null, null, null,
                also.length == 0 ? null : List.of(also));
    }

    private PipelineSaveRequest request(Stream... streams) {
        PipelineSaveRequest base = definition("wdi", "https://api.example.com", null);
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(),
                new PipelineDefinition(base.definition().http(), null, List.of(streams)), base.sourceKey(),
                base.upstreamPipelineId(), base.operatorUserId(), base.notification(), base.freshnessMinutes());
    }
}
