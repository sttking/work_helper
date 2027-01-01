package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NumberOverflow;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save refuses an overflow policy on a column that is not a decimal, round-or-null without a floor above
 * zero, a floor under another policy, and any policy on a key or cursor column, naming the Stream and the column;
 * a decimal column that rounds, or rounds or nulls out with a floor, saves.
 * Rule: DP-C3
 */
class PipelineOverflowSaveChecksTest extends PipelineServiceTestBase {

    private static Column decimal(String name, NumberOverflow overflow, String floor) {
        return new Column(name, NeutralType.DECIMAL, null, 31, 12, null, null, null, null, null, null, overflow,
                floor == null ? null : new BigDecimal(floor));
    }

    @Test
    void aDecimalColumnThatRoundsOrRoundsOrNullsOutWithAFloorSaves() {
        String admin = systemAdmin();
        actAs(admin);

        assertThatCode(() -> service.save(admin, null, request(key(),
                decimal("v", NumberOverflow.ROUND, null), decimal("w", NumberOverflow.ROUND_OR_NULL, "0.0005"))))
                .doesNotThrowAnyException();
    }

    @Test
    void aPolicyTheSaveCannotStandBehindIsRefusedNamingTheColumn() {
        String admin = systemAdmin();
        actAs(admin);
        Column notDecimal = new Column("v", NeutralType.TEXT, 20, null, null, null, null, null, null, null, null,
                NumberOverflow.ROUND, null);
        Map<String, PipelineSaveRequest> refused = Map.of(
                "DECIMAL 칸에만", request(key(), notDecimal),
                "overflowFloor 가 있어야", request(key(), decimal("v", NumberOverflow.ROUND_OR_NULL, null)),
                "0 보다 큰", request(key(), decimal("v", NumberOverflow.ROUND_OR_NULL, "0")),
                "ROUND_OR_NULL 에만", request(key(), decimal("v", NumberOverflow.ROUND, "0.1")),
                "key·cursor 칸 'id'", request(decimal("id", NumberOverflow.ROUND, null),
                        decimal("v", NumberOverflow.ROUND, null)));
        refused.forEach((reason, r) -> assertThatThrownBy(() -> service.save(admin, null, r)).as(reason)
                .isInstanceOf(BusinessException.class).hasMessageContaining("wdi_value").hasMessageContaining(reason));
    }

    private static Column key() {
        return Column.of("id", NeutralType.TEXT, 20, null, null, null, null);
    }

    private PipelineSaveRequest request(Column... columns) {
        Stream stream = new Stream("wdi_value", SyncMode.FULL_REFRESH_OVERWRITE, null, null, List.of(columns),
                List.of("id"), null, null, null, null, null, null, null, null, null);
        PipelineSaveRequest base = definition("wdi", "https://api.example.com", null);
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(),
                new PipelineDefinition(base.definition().http(), null, List.of(stream)), base.sourceKey(),
                base.upstreamPipelineId(), base.operatorUserId(), base.notification(), base.freshnessMinutes());
    }
}
