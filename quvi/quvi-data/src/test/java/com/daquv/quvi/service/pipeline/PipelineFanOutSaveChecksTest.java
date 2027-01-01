package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Child;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.ColumnHandling;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Explode;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.UnpivotItem;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.dto.pipeline.SyncMode;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a save refuses a child table that makes its rows from none or more than one of an array, an unpivot and an
 * explode, an unpivot that names no field or one name twice, an explode with no path or separator, and a child that
 * reads or loads a parent field the parent keeps out or loads encrypted; a well-formed one saves.
 * Rule: DP-C3
 */
class PipelineFanOutSaveChecksTest extends PipelineServiceTestBase {

    private static final List<UnpivotItem> ITEMS = List.of(new UnpivotItem("5", "m005Te"), new UnpivotItem("10", "m01Te"));

    private static Column col(String name, String path) {
        return Column.of(name, NeutralType.TEXT, 50, null, null, path, null);
    }

    private static Child child(String path, List<UnpivotItem> unpivot, Explode explode, String rowFilter, Column... cols) {
        return new Child(path, "soil_temp", List.of(cols), null, unpivot, explode, rowFilter, null);
    }

    @Test
    void anUnpivotAndAnExplodeChildSave() {
        String admin = systemAdmin();
        actAs(admin);

        assertThatCode(() -> service.save(admin, null, request(
                child(null, ITEMS, null, "_value IS NOT NULL", col("depth", "_name"), col("temp", "_value"),
                        col("day", "tm"))))).doesNotThrowAnyException();
    }

    @Test
    void aChildWithoutExactlyOneWayToMakeRowsOrWithAnIncompleteWayIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        Map<String, PipelineSaveRequest> refused = Map.of(
                "행을 만들 곳이 없습니다", request(child(null, null, null, null, col("v", "_value"))),
                "중 하나만 둡니다", request(child("lines", ITEMS, null, null, col("v", "_value"))),
                "칸이 하나도 없습니다", request(child(null, List.of(), null, null, col("v", "_value"))),
                "이름 '5' 이(가) 겹칩니다", request(child(null,
                        List.of(new UnpivotItem("5", "a"), new UnpivotItem("5", "b")), null, null, col("v", "_value"))),
                "구분자(separator)가 비었습니다", request(child(null, null, new Explode("illName", ""), null, col("v", "_piece"))),
                "경로(path)가 비었습니다", request(child(null, null, new Explode(" ", ","), null, col("v", "_piece"))),
                "행 조건", request(child(null, ITEMS, null, "SELECT 1", col("v", "_value"))));
        refused.forEach((reason, r) -> assertThatThrownBy(() -> service.save(admin, null, r)).as(reason)
                .isInstanceOf(BusinessException.class).hasMessageContaining("soil_temp").hasMessageContaining(reason));
    }

    @Test
    void aChildCannotReadOrLoadAFieldTheParentKeepsOutOrEncrypts() {
        String admin = systemAdmin();
        actAs(admin);
        Column hidden = new Column("m005te", NeutralType.TEXT, 50, null, null, "m005Te", null, ColumnHandling.NOT_LOADED,
                null, null);
        Column hiddenByExpression = new Column("temp_kept_out", NeutralType.TEXT, 50, null, null, null, null,
                ColumnHandling.NOT_LOADED, null, null, "TRIM(m005Te)");
        Map<String, PipelineSaveRequest> refused = Map.of(
                "loaded beside a parent expression", request(List.of(hiddenByExpression),
                        child(null, ITEMS, null, null, col("temp", "_value"))),
                "unpivot value loaded", request(List.of(hidden), child(null, ITEMS, null, null, col("temp", "_value"))),
                "parent field loaded", request(List.of(hidden), child(null, ITEMS, null, null, col("raw", "m005Te"))),
                "expression reads it", request(List.of(hidden), child(null, null, new Explode("m005Te", ","), null,
                        new Column("p", NeutralType.TEXT, 50, null, null, null, null, null, null, null, "UPPER(m005Te)"))));
        refused.forEach((reason, r) -> assertThatThrownBy(() -> service.save(admin, null, r)).as(reason)
                .isInstanceOf(BusinessException.class).hasMessageContaining("m005Te"));
    }

    private PipelineSaveRequest request(Child child) {
        return request(List.of(), child);
    }

    private PipelineSaveRequest request(List<Column> extra, Child child) {
        List<Column> columns = new java.util.ArrayList<>(List.of(col("id", "id"), col("tm", "tm")));
        columns.addAll(extra);
        Stream s = new Stream("asos", SyncMode.FULL_REFRESH_OVERWRITE, null, null, columns, List.of("id"), null, null, null,
                null, null, null, null, List.of(child), null, null, null, null);
        PipelineSaveRequest base = definition("asos", "https://api.example.com", null);
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(),
                new PipelineDefinition(base.definition().http(), null, List.of(s)), base.sourceKey(),
                base.upstreamPipelineId(), base.operatorUserId(), base.notification(), base.freshnessMinutes());
    }
}
