package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save refuses a Stream table or child table whose name has the form the load gives the tables it makes
 * beside a target (new, staging, set aside, generation), naming it: another Stream's load would take that table for its
 * own leftover or set-aside table.
 * Rule: DP-C3
 */
class PipelineLoadNameRefusedTest extends PipelineServiceTestBase {

    private static final List<Column> COLUMNS = List.of(Column.of("code", NeutralType.TEXT, 20, null, null, null, null));

    @Test
    void aStreamTableNamedLikeALoadTableIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        for (String table : List.of("sales_qpn", "sales_qps", "sales_qpo", "sales_qg3")) {
            assertThatThrownBy(() -> service.save(admin, null, request(table, List.of())))
                    .as(table).isInstanceOf(BusinessException.class).hasMessageContaining(table);
        }
    }

    @Test
    void aChildTableNamedLikeALoadTableIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        Child child = new Child("lines", "sales_line_qg0",
                List.of(Column.of("sku", NeutralType.TEXT, 20, null, null, null, null)), null);

        assertThatThrownBy(() -> service.save(admin, null, request("sales", List.of(child))))
                .isInstanceOf(BusinessException.class).hasMessageContaining("sales_line_qg0");
    }

    private PipelineSaveRequest request(String table, List<Child> children) {
        PipelineSaveRequest base = definition("names", "https://api.example.com/a", null);
        Stream s = new Stream(table, SyncMode.FULL_REFRESH_OVERWRITE, null, null, COLUMNS,
                children.isEmpty() ? null : List.of("code"), null, null, null, null, null, null, null,
                children.isEmpty() ? null : children, null);
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(), new PipelineDefinition(base.definition().http(), null, List.of(s)),
                base.sourceKey(), base.upstreamPipelineId(), base.operatorUserId(), base.notification(),
                base.freshnessMinutes());
    }
}
