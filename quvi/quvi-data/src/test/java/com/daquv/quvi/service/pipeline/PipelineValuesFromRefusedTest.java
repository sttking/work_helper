package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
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
 * invariant — a save refuses a value slice that reads its values from a Stream or column the Pipeline does not have, from
 * a column not loaded as it is, from its own table, from Streams that read from each other in a ring, or that also writes
 * values in the definition; one reading another Stream's loaded column saves.
 * Rule: DP-C3
 */
class PipelineValuesFromRefusedTest extends PipelineServiceTestBase {

    @Test
    void aSliceReadingAnotherStreamsLoadedColumnSaves() {
        String admin = systemAdmin();
        actAs(admin);

        assertThatCode(() -> service.save(admin, null, request(
                indicators(null), values("wdi_value", new ValuesFrom("wdi_indicator", "code"), null))))
                .doesNotThrowAnyException();
    }

    @Test
    void aSliceReadingWhatThePipelineCannotGiveIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        List<PipelineSaveRequest> refused = List.of(
                request(indicators(null), values("wdi_value", new ValuesFrom("wdi_country", "code"), null)),
                request(indicators(null), values("wdi_value", new ValuesFrom("wdi_indicator", "label"), null)),
                request(indicators(ColumnHandling.NOT_LOADED), values("wdi_value", new ValuesFrom("wdi_indicator", "code"), null)),
                request(indicators(null), values("wdi_value", new ValuesFrom("wdi_value", "indicator"), null)),
                request(indicators(null), values("wdi_value", new ValuesFrom("wdi_indicator", "code"), List.of("A"))));
        for (PipelineSaveRequest r : refused) {
            assertThatThrownBy(() -> service.save(admin, null, r)).isInstanceOf(BusinessException.class)
                    .hasMessageContaining("wdi_value");
        }
    }

    @Test
    void streamsReadingFromEachOtherInARingAreRefused() {
        String admin = systemAdmin();
        actAs(admin);

        assertThatThrownBy(() -> service.save(admin, null, request(
                values("wdi_a", new ValuesFrom("wdi_b", "indicator"), null),
                values("wdi_b", new ValuesFrom("wdi_a", "indicator"), null))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("wdi_a → wdi_b → wdi_a");
    }

    private static Stream indicators(ColumnHandling handling) {
        Column code = new Column("code", NeutralType.TEXT, 20, null, null, null, null, handling, null, null);
        Column name = Column.of("name", NeutralType.TEXT, 100, null, null, null, null);
        return new Stream("wdi_indicator", SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(code, name), null, null,
                null, null, null, null, null, null, null, null);
    }

    private static Stream values(String table, ValuesFrom from, List<String> fixed) {
        List<Column> columns = List.of(
                Column.of("indicator", NeutralType.TEXT, 20, null, null, PipelineDefinition.SLICE_VALUE, null),
                Column.of("amount", NeutralType.TEXT, 10, null, null, null, null));
        return new Stream(table, SyncMode.FULL_REFRESH_OVERWRITE, new StreamHttp("/values/${value}", null, null, null,
                null), null, columns, null, null, null, null, null, null, null, null, null,
                new Slicing(SliceKind.VALUES, null, null, fixed, from));
    }

    private PipelineSaveRequest request(Stream... streams) {
        PipelineSaveRequest base = definition("wdi", "https://api.example.com", null);
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(),
                new PipelineDefinition(base.definition().http(), null, List.of(streams)), base.sourceKey(),
                base.upstreamPipelineId(), base.operatorUserId(), base.notification(), base.freshnessMinutes());
    }
}
