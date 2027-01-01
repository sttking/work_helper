package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save refuses a column expression or row filter outside a column expression's form, a column that names
 * both a path and an expression, and an expression or row filter that reads the field of a column kept out or loaded
 * encrypted, whether that column reads it by path or by its own expression, naming the Stream and the column or the row
 * filter; a well-formed one saves.
 * Rule: DP-C3
 */
class PipelineExpressionSaveChecksTest extends PipelineServiceTestBase {

    @Test
    void aWellFormedExpressionAndRowFilterSave() {
        String admin = systemAdmin();
        actAs(admin);

        assertThatCode(() -> service.save(admin, null, request(stream(
                computed("id", null, "indicator || '|' || country"), Column.of("indicator", NeutralType.TEXT, 20,
                        null, null, null, null), "value IS NOT NULL"))))
                .doesNotThrowAnyException();
    }

    @Test
    void anExpressionOrRowFilterTheSaveCannotStandBehindIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        Column hidden = new Column("country", NeutralType.TEXT, 20, null, null, null, null, ColumnHandling.NOT_LOADED,
                null, null);
        Map<String, PipelineSaveRequest> refused = Map.of(
                "칸 'id' 의 식", request(stream(computed("id", null, "SELECT 1"), hidden, null)),
                "경로와 식 중 하나만", request(stream(computed("id", "code", "indicator || country"), hidden, null)),
                "행 조건", request(stream(computed("id", null, "indicator"), hidden, "value % 2 > 1")),
                "field 'country'", request(stream(computed("id", null, "indicator || '|' || country"), hidden, null)),
                "field 'country.name'", request(stream(computed("id", null, "indicator"), hidden, "country.name = 'x'")));
        refused.forEach((reason, r) -> assertThatThrownBy(() -> service.save(admin, null, r)).as(reason)
                .isInstanceOf(BusinessException.class).hasMessageContaining("wdi_value").hasMessageContaining(reason));
    }

    @Test
    void aFieldAKeptOutColumnReadsByExpressionIsGuardedFromEveryOtherExpression() {
        String admin = systemAdmin();
        actAs(admin);
        Column hidden = new Column("ssn_kept_out", NeutralType.TEXT, 50, null, null, null, null, ColumnHandling.NOT_LOADED,
                null, null, "TRIM(ssn)");

        assertThatCode(() -> service.save(admin, null, request(stream(computed("id", null, "TRIM(indicator)"), hidden,
                "value IS NOT NULL")))).doesNotThrowAnyException();
        Map<String, PipelineSaveRequest> refused = Map.of(
                "the same expression", request(stream(computed("ssn_copy", null, "TRIM(ssn)"), hidden, null)),
                "another letter case", request(stream(computed("ssn_copy", null, "UPPER(SSN)"), hidden, null)),
                "row filter", request(stream(computed("id", null, "indicator"), hidden, "ssn = 'x'")));
        refused.forEach((what, r) -> assertThatThrownBy(() -> service.save(admin, null, r)).as(what)
                .isInstanceOf(BusinessException.class).hasMessageContaining("wdi_value")
                .hasMessageContaining("'ssn_kept_out'"));
    }

    private static Column computed(String name, String path, String expression) {
        return new Column(name, NeutralType.TEXT, 50, null, null, path, null, null, null, null, expression);
    }

    private static Stream stream(Column computed, Column other, String rowFilter) {
        return new Stream("wdi_value", SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(computed, other), null,
                null, null, null, null, null, null, null, null, null, null, rowFilter, null);
    }

    private PipelineSaveRequest request(Stream... streams) {
        PipelineSaveRequest base = definition("wdi", "https://api.example.com", null);
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(),
                new PipelineDefinition(base.definition().http(), null, List.of(streams)), base.sourceKey(),
                base.upstreamPipelineId(), base.operatorUserId(), base.notification(), base.freshnessMinutes());
    }
}
