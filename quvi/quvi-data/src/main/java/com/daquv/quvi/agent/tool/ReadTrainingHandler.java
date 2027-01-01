package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ReadTrainingArgs;
import com.daquv.quvi.controller.DecisionTrainingController;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * ReadTraining — Decision Training 화면의 읽기 하나. view 마다 그 view 의 부품이 읽는다. 다른 종류의 training 은 view 로 더한다.
 */
public class ReadTrainingHandler extends AbstractToolHandler<ToolState, ReadTrainingArgs> {

    public static final String EXAMPLES = "examples";
    // 화면 view 는 Agent 화면의 Decision Training 판이 읽는 행 그대로다 — offset 은 잘린 본문을 이어 읽는 자리다.
    public static final String NODES = DecisionTrainingScreenView.NODES;
    public static final String TRAINING_SET = DecisionTrainingScreenView.TRAINING_SET;
    public static final String EXAMPLE = DecisionTrainingScreenView.EXAMPLE;
    private static final List<String> VIEWS = List.of(EXAMPLES, NODES, TRAINING_SET, EXAMPLE);
    private static final Map<String, Set<String>> TAKES = Map.ofEntries(
            Map.entry(EXAMPLES, Set.of("node", "ids", "source", "legacyKey", "answer", "status", "withInput", "page",
                    "size")),
            Map.entry(NODES, Set.of("offset")),
            Map.entry(TRAINING_SET, Set.of("node", "status", "answer", "workflowId", "page", "size", "offset")),
            Map.entry(EXAMPLE, Set.of("id", "offset")));
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private final Map<String, ToolHandler<ToolState>> parts;

    /** @param parts view → 그 view 를 읽는 부품. 없는 view 는 이 서버에서 읽지 못한다고 답한다 */
    public ReadTrainingHandler(Map<String, ToolHandler<ToolState>> parts) {
        super(ReadTrainingArgs.class);
        this.parts = Map.copyOf(parts);
    }

    /** 화면 view 마다 그 view 를 읽는 부품 — 생성자의 parts 에 더한다. */
    public static Map<String, ToolHandler<ToolState>> screenViews(DecisionTrainingController training) {
        Map<String, ToolHandler<ToolState>> views = new LinkedHashMap<>();
        DecisionTrainingScreenView.VIEWS.forEach(v -> views.put(v, new DecisionTrainingScreenView(v, training)));
        return views;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_TRAINING.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadTrainingArgs args) throws Exception {
        String given = Strings.stripToNull(args.view());
        if (given == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "view is required: one of " + VIEWS);
        }
        String view = VIEWS.stream().filter(v -> v.equalsIgnoreCase(given)).findFirst().orElse(null);
        if (view == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "view `" + given + "` is not one of " + VIEWS);
        }
        Map<String, Object> fields = new LinkedHashMap<>(JsonMappers.DEFAULT.convertValue(args, MAP));
        fields.remove("view");
        try {
            ReadToolResponse.rejectUntaken(view, fields, TAKES.get(view));
        } catch (ReadToolResponse.Rejected r) {
            return r.response;
        }
        ToolHandler<ToolState> part = parts.get(view);
        if (part == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "view " + view + " cannot be read on this "
                    + "server; a person reads it on the Agent screen's Decision Training.");
        }
        return part.execute(state, toolName, fields);
    }
}
