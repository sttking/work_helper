package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.SampleTrainingExamplesArgs;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;

/** EditTraining op sampleExamples — 운영 중 head 가 고른 것을 선택지마다 무작위로 뽑아 답 없는 SAMPLE 예제로 둔다(DN-I11). */
public class SampleTrainingExamplesHandler extends AbstractToolHandler<ToolState, SampleTrainingExamplesArgs> {

    private final DecisionTrainingSetService trainingSet;
    private final SettingService settingService;

    public SampleTrainingExamplesHandler(DecisionTrainingSetService trainingSet, SettingService settingService) {
        super(SampleTrainingExamplesArgs.class);
        this.trainingSet = trainingSet;
        this.settingService = settingService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_TRAINING.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, SampleTrainingExamplesArgs args) {
        if (args.perChoice() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "perChoice is required — 1 to 50");
        }
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        DecisionNodeSpec spec = DecisionToolArgs.node(args.node());
        Map<String, Integer> sampled = trainingSet.sample(universeId, state.getVersionId(), state.getUserId(),
                spec.nodeType(), args.perChoice());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("node", spec.nodeType().name());
        data.put("sampled", sampled);
        if (sampled.values().stream().mapToInt(Integer::intValue).sum() == 0) {
            data.put("note", "Nothing was sampled: no recent turn of this node was decided by a Decision Head, or every "
                    + "item a head scored is already a Training Example.");
        }
        return ToolResponse.success(data);
    }
}
