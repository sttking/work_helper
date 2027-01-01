package com.daquv.quvi.service.mcp.server;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.PipelineController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.pipeline.PipelinePreviewRequest;
import com.daquv.quvi.dto.pipeline.PipelinePreviewView;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.pipeline.PipelineDefinitionReader;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * Pipelines 화면의 원천 미리보기 — 누른 System Admin 에게 가린 레코드 몇 개까지 보인다. 앱 전용이다: 레코드는 고객 데이터라 agent 는
 * EditPipelines 의 시험으로 찾은 모양만 받는다.
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpPipelinePreviewTool implements McpScreenTool {

    public static final String NAME = "PreviewPipeline";

    static final String ARG_PIPELINE = "pipelineId";
    static final String ARG_STREAM = "stream";
    static final String ARG_DEFINITION = "definition";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final PipelineController pipelines;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "Fetches one page of one Stream with a Pipeline definition as typed, saved or not, and loads and keeps "
                + "nothing. Returns {stream, fetched, sample, fields, arrays}: a few of the source's records as JSON text "
                + "with the values of do not load and load encrypted columns masked, and the fields and record arrays "
                + "found. System Admin only.";
    }

    @Override
    public ObjectNode inputSchema() {
        ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject(ARG_PIPELINE).put("type", "integer").put("minimum", 1)
                .put("description", "The saved Pipeline whose source key and uploaded files are used. Omit it for one not "
                        + "saved yet.");
        properties.putObject(ARG_STREAM).put("type", "string")
                .put("description", "The Stream to fetch, by its table. Omit it for the first.");
        properties.putObject(ARG_DEFINITION).put("type", "object")
                .put("description", "What a save of the Pipeline would send: sourceKind, definition and the rest. It holds no "
                        + "sourceKey.");
        schema.putArray("required").add(ARG_DEFINITION);
        schema.put("additionalProperties", false);
        return schema;
    }

    @Override
    public boolean openTo(String userId) {
        return AuthContext.hasRole(QuviRole.SYSTEM_ADMIN);
    }

    @Override
    public JsonNode call(String userId, Map<String, Object> arguments) {
        Long pipelineId = McpMyRecordTools.positive(arguments, ARG_PIPELINE);
        if (!(arguments.get(ARG_DEFINITION) instanceof Map<?, ?> typed)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_DEFINITION + "' must be an object");
        }
        PipelineSaveRequest definition = PipelineDefinitionReader.request(MAPPER.valueToTree(typed));
        // 원천 key 는 사람이 카드에 친다 — 화면의 호출에 실려 오면 앱이 key 를 든 것이다.
        if (definition.sourceKey() != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'sourceKey' is not taken here; the key saved with "
                    + "the Pipeline is used");
        }
        McpMyRecordTools.requireTheCallsPerson(userId);
        ResponseEntity<SuccessResponse<PipelinePreviewView>> response = pipelines.preview(new PipelinePreviewRequest(
                pipelineId, Strings.blankToNull(McpToolSupport.stringArg(arguments, ARG_STREAM)), definition));
        return MAPPER.valueToTree(response.getBody().getData());
    }

    /** 앱 전용 표시를 보지 않는 host 의 모델에게도 레코드는 가지 않게 한다 — 화면은 {@code structuredContent} 를 읽는다. */
    @Override
    public JsonNode summary(JsonNode data) {
        ObjectNode out = data.deepCopy();
        out.remove("sample");
        return out;
    }
}
