package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.EditTrainingExamplesArgs;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.TrainingExampleStatus;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;
import com.daquv.quvi.service.decision.DecisionTrainingSetService.Filter;
import com.daquv.quvi.util.JsonMappers;

/**
 * EditTraining op editExamples — 예제를 USED·EXCLUDED 로 두거나 Version 에서 빼거나, 한 예제의 memo 를 쓴다. 답은 여기서 바꾸지 않는다 —
 * 사람만 고른다(DN-I3). 조건으로 고칠 때는 읽은 수(expectedCount)가 지금 수와 같아야 쓴다.
 */
public class EditTrainingExamplesHandler extends AbstractToolHandler<ToolState, EditTrainingExamplesArgs> {

    static final String REMOVED = "REMOVED";

    private final DecisionTrainingSetService trainingSet;
    private final SettingService settingService;

    public EditTrainingExamplesHandler(DecisionTrainingSetService trainingSet, SettingService settingService) {
        super(EditTrainingExamplesArgs.class);
        this.trainingSet = trainingSet;
        this.settingService = settingService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_TRAINING.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditTrainingExamplesArgs args) {
        boolean byIds = args.ids() != null && !args.ids().isEmpty();
        if (byIds == (args.filter() != null)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Pass exactly one of ids and filter");
        }
        boolean hasMemo = args.memo() != null;
        String status = args.status() == null ? null : args.status().strip().toUpperCase(Locale.ROOT);
        if (status == null && !hasMemo) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "Give status (USED, EXCLUDED or REMOVED) or memo");
        }
        if (status != null && !Set.of("USED", "EXCLUDED", REMOVED).contains(status)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "status must be USED, EXCLUDED or REMOVED");
        }
        if (hasMemo && (!byIds || args.ids().size() != 1 || status != null)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "memo is set on exactly one example, by ids with one id and no status");
        }
        if (args.filter() != null && args.expectedCount() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "expectedCount is required with filter — the total ReadTraining view examples returned for that filter");
        }
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        DecisionNodeSpec spec = DecisionToolArgs.node(args.node());
        Long versionId = state.getVersionId();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("node", spec.nodeType().name());
        if (hasMemo) {
            trainingSet.update(universeId, versionId, args.ids().get(0),
                    JsonMappers.DEFAULT.createObjectNode().put("memo", args.memo().isEmpty() ? null : args.memo()));
            data.put("updated", 1);
        } else {
            boolean remove = REMOVED.equals(status);
            TrainingExampleStatus target = remove ? null
                    : DecisionToolArgs.enumOf(TrainingExampleStatus.class, status, "status");
            data.put("updated", trainingSet.setStatus(universeId, versionId, spec.nodeType(), filterOf(spec, args),
                    args.expectedCount(), target, remove));
            data.put("status", status);
        }
        data.put("usedAnswered", trainingSet.usedAnswered(universeId, versionId, spec.nodeType()));
        return ToolResponse.success(data);
    }

    private static Filter filterOf(DecisionNodeSpec spec, EditTrainingExamplesArgs args) {
        if (args.ids() != null && !args.ids().isEmpty()) {
            return new Filter(args.ids(), null, null, null, null);
        }
        EditTrainingExamplesArgs.Filter f = args.filter();
        return new Filter(null, DecisionToolArgs.enumOf(DecisionExampleSource.class, f.source(), "filter.source"),
                f.legacyKey(), DecisionToolArgs.answer(spec, f.answer()),
                DecisionToolArgs.enumOf(TrainingExampleStatus.class, f.status(), "filter.status"));
    }
}
