package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.tool.settings.PipelinesSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.controller.PipelineController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.pipeline.PipelineView;
import org.springframework.http.ResponseEntity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** ReadPipelines view objects — Pipelines 화면의 Pipeline Object 목록을 그 화면과 같은 컨트롤러로. */
public class PipelineObjectsView implements SettingAreaPart {

    static final String VIEW = "objects";

    private final PipelineController controller;

    public PipelineObjectsView(PipelineController controller) {
        this.controller = controller;
    }

    @Override
    public String area() {
        return "pipelines";
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(VIEW, "Every Pipeline Object: a schema or table this server created in a target DB "
                + "Source, listed until it is dropped — also after the Pipeline that made it was deleted "
                + "(pipelineDeleted true, pipelineName kept). Ordered by DB Source, schema and name. Returns count and "
                + "items with id (what op dropObject takes), kind (SCHEMA or TABLE), dbSourceId, dbSourceName, "
                + "schemaName, objectName, pipelineId, pipelineName, pipelineDeleted, createdAt, streamTable, setAsideAt (a "
                + "generation a revert can swap back), present (whether the last read found it; null before the first "
                + "read), rowCount, checkedAt and lastLoadAt.", List.of()));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        return ReadToolResponse.read(VIEW, offset, () -> {
            List<PipelineView.ObjectView> objects = dataOf(controller.objects());
            List<Map<String, Object>> items = objects == null ? List.of()
                    : objects.stream().map(PipelinesSettingArea::objectRow).toList();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("count", items.size());
            out.put("items", items);
            return out;
        });
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
