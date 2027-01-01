package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.controller.EvalExecutionController;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ReadEvalArgs;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * ReadEval — Eval 화면의 읽기 하나. view 마다 그 view 의 부품이 읽는다. view 를 안 주면 status 다.
 */
public class ReadEvalHandler extends AbstractToolHandler<ToolState, ReadEvalArgs> {

    public static final String STATUS = "status";
    public static final String RUNS = "runs";
    private static final List<String> VIEWS = viewNames();
    private static final Map<String, Set<String>> TAKES = takes();
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};

    private final Map<String, ToolHandler<ToolState>> parts;

    /** @param parts view → 그 view 를 읽는 부품. 없는 view 는 이 서버에서 읽지 못한다고 답한다 */
    public ReadEvalHandler(Map<String, ToolHandler<ToolState>> parts) {
        super(ReadEvalArgs.class);
        this.parts = Map.copyOf(parts);
    }

    private static List<String> viewNames() {
        List<String> views = new ArrayList<>(List.of(STATUS, RUNS));
        views.addAll(EvalScreenView.TAKES.keySet());
        return List.copyOf(views);
    }

    private static Map<String, Set<String>> takes() {
        Map<String, Set<String>> takes = new HashMap<>(EvalScreenView.TAKES);
        takes.put(STATUS, Set.of("runId", "evalCaseIds", "evalCaseRange", "withQuestions", "withResultPreview", "withHistory"));
        takes.put(RUNS, Set.of("limit", "offset"));
        return Map.copyOf(takes);
    }

    /** 화면 view 마다 그 view 를 읽는 부품 — 생성자의 parts 에 더한다. */
    public static Map<String, ToolHandler<ToolState>> screenViews(EvalExecutionController tests,
                                                                         SettingService settingService,
                                                                         EvalReadings splits) {
        Map<String, ToolHandler<ToolState>> views = new LinkedHashMap<>();
        EvalScreenView.TAKES.keySet().forEach(v -> views.put(v, new EvalScreenView(v, tests, settingService, splits)));
        return views;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_EVAL.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadEvalArgs args) throws Exception {
        String given = Strings.stripToNull(args.view());
        String view = STATUS;
        if (given != null) {
            view = VIEWS.stream().filter(v -> v.equalsIgnoreCase(given)).findFirst().orElse(null);
            if (view == null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "view `" + given + "` is not one of " + VIEWS);
            }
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
                    + "server; a person reads it on the Eval screen.");
        }
        return part.execute(state, toolName, fields);
    }
}
