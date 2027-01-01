package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.SliceKind;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Slicing;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.StreamHttp;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ValuesFrom;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.PipelineView;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save refuses a written slice value that places a run variable other than the run date and the period's
 * start and end, or a date in a pattern that cannot be read, naming the value; and refuses a slice marked first with
 * records that does not write its values or is not its Stream's only slice. A marked slice of written date values
 * saves and is read back with its mark.
 * Rule: DP-C3
 */
class PipelineSliceValueSaveChecksTest extends PipelineServiceTestBase {

    private static final List<String> DAYS = List.of("${date:yyyyMMdd:-1}", "${date:yyyyMMdd:-2}");

    @Test
    void aMarkedSliceOfWrittenDateValuesSavesWithItsMark() {
        String admin = systemAdmin();
        actAs(admin);

        PipelineView saved = service.save(admin, null, request(daily("/d/${value}", values(DAYS, Boolean.TRUE))));

        Slicing kept = saved.definition().streamsOrEmpty().get(0).slicing();
        assertThat(kept.stopsAtFirstWithRecords()).isTrue();
        assertThat(kept.values()).isEqualTo(DAYS);
    }

    @Test
    void aWrittenValueWithAVariableARunCannotFillBeforeItsCallsIsRefused() {
        String admin = systemAdmin();
        actAs(admin);

        for (String value : List.of("${cursor}", "${keyFrom}", "y${value}", "${date:foo}")) {
            assertThatThrownBy(() -> service.save(admin, null,
                    request(daily("/d/${value}", values(List.of("20261130", value), null)))))
                    .as(value).isInstanceOf(BusinessException.class).hasMessageContaining(value);
        }
    }

    @Test
    void aMarkOnASliceThatDoesNotWriteItsValuesOrIsNotTheOnlySliceIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        Stream catalog = new Stream("catalog", SyncMode.FULL_REFRESH_OVERWRITE, null, null,
                List.of(Column.of("day", NeutralType.TEXT, 20, null, null, null, null)), null, null, null, null, null,
                null, null, null, null, null);
        Slicing read = new Slicing(SliceKind.VALUES, null, null, null, new ValuesFrom("catalog", "day"), null,
                Boolean.TRUE);
        Slicing period = new Slicing(SliceKind.PERIOD, 1, null, null, null, null, Boolean.TRUE);
        Slicing regions = new Slicing(SliceKind.VALUES, null, null, List.of("r1", "r2"), null, "region");

        for (PipelineSaveRequest refused : List.of(
                request(catalog, daily("/d/${value}", read)),
                request(daily("/d/${start:yyyyMMdd}", period)),
                request(daily("/d/${value}/${value.region}", values(DAYS, Boolean.TRUE), regions)))) {
            assertThatThrownBy(() -> service.save(admin, null, refused))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("firstWithRecords");
        }
    }

    private static Slicing values(List<String> values, Boolean firstWithRecords) {
        return new Slicing(SliceKind.VALUES, null, null, values, null, null, firstWithRecords);
    }

    private static Stream daily(String path, Slicing first, Slicing... also) {
        return new Stream("daily", SyncMode.FULL_REFRESH_OVERWRITE, new StreamHttp(path, null, null, null, null), null,
                List.of(Column.of("code", NeutralType.TEXT, 20, null, null, null, null)), null, null, null, null, null,
                null, null, null, null, first, null, null, null, also.length == 0 ? null : List.of(also));
    }

    private PipelineSaveRequest request(Stream... streams) {
        PipelineSaveRequest base = definition("lookback", "https://api.example.com", null);
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(),
                new PipelineDefinition(base.definition().http(), null, List.of(streams)), base.sourceKey(),
                base.upstreamPipelineId(), base.operatorUserId(), base.notification(), base.freshnessMinutes());
    }
}
