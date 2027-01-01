package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ListTrainingExamplesArgs;
import com.daquv.quvi.dto.decision.DecisionEarlierExchangeDto;
import com.daquv.quvi.entity.DecisionExample;
import com.daquv.quvi.entity.DecisionExampleSource;
import com.daquv.quvi.entity.TrainingExampleStatus;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;
import com.daquv.quvi.service.decision.DecisionTrainingSetService.ExamplePage;
import com.daquv.quvi.service.decision.DecisionTrainingSetService.ExampleView;
import com.daquv.quvi.service.decision.DecisionTrainingSetService.Filter;

/**
 * ReadTraining view examples — 이 대화의 Version 이 쓰는 Training Set 한 쪽. 판정 입력은 고객 데이터라 물을 때만, 한 쪽을 좁혀 싣는다.
 * 그것을 읽는 범위는 Trace 와 같다: 이 도구가 실리는 사람(CURATION_READERS)이 곧 남의 turn 을 읽는 역할이고, 예제는 그 Universe 의
 * turn 에서만 온다.
 */
public class ListTrainingExamplesHandler extends AbstractToolHandler<ToolState, ListTrainingExamplesArgs> {

    static final int MAX_WITH_INPUT = 20;

    private final DecisionTrainingSetService trainingSet;
    private final SettingService settingService;

    public ListTrainingExamplesHandler(DecisionTrainingSetService trainingSet, SettingService settingService) {
        super(ListTrainingExamplesArgs.class);
        this.trainingSet = trainingSet;
        this.settingService = settingService;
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
    protected String handle(ToolState state, String toolName, ListTrainingExamplesArgs args) {
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        DecisionNodeSpec spec = DecisionToolArgs.node(args.node());
        boolean withInput = Boolean.TRUE.equals(args.withInput());
        int size = args.size() == null || args.size() < 1 ? 50 : args.size();
        if (withInput && size > MAX_WITH_INPUT) {
            size = MAX_WITH_INPUT;
        }
        Filter filter = new Filter(args.ids(),
                DecisionToolArgs.enumOf(DecisionExampleSource.class, args.source(), "source"), args.legacyKey(),
                DecisionToolArgs.answer(spec, args.answer()),
                DecisionToolArgs.enumOf(TrainingExampleStatus.class, args.status(), "status"));
        int page = args.page() == null || args.page() < 0 ? 0 : args.page();
        ExamplePage found = trainingSet.page(universeId, state.getVersionId(), spec.nodeType(), filter, page, size,
                withInput);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ExampleView v : found.items()) {
            items.add(row(v, withInput));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("node", spec.nodeType().name());
        data.put("choices", spec.meanings());
        data.put("total", found.total());
        data.put("page", page);
        data.put("size", size);
        data.put("hasMore", (long) (page + 1) * size < found.total());
        data.put("distribution", found.distribution());
        data.put("items", items);
        return ToolResponse.success(data);
    }

    static Map<String, Object> row(ExampleView v, boolean withInput) {
        DecisionExample e = v.example();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", e.getId());
        row.put("source", e.getSource().name());
        row.put("legacyKey", DecisionTrainingSetService.hasLegacyKey(e) ? true : null);
        row.put("status", e.getStatus().name());
        row.put("answer", e.getAnswer());
        row.put("itemName", e.getItemName());
        row.put("memo", e.getMemo());
        row.put("sourceWorkflowId", e.getSourceWorkflowId());
        // 가린 예제의 served pick 도 내지 않는다 — HEAD 가 판정한 대상에서는 그것이 곧 참고 판정이다
        if (e.getServedPick() != null && !v.referenceHidden()) {
            row.put("servedPick", e.getServedPick());
            row.put("servedHeadId", e.getServedHeadId());
        }
        row.put("referenceHidden", v.referenceHidden());
        row.put("reference", v.referenceHidden() ? null : e.getReferenceAnswer());
        row.put("referenceBackend", v.referenceHidden() ? null : e.getReferenceBackend());
        if (withInput) {
            row.put("input", v.input());
            if (v.earlierExchanges() != null) {
                row.put("earlierExchanges", earlierExchanges(v.earlierExchanges()));
            }
        }
        row.values().removeIf(Objects::isNull);
        return row;
    }

    // 빈 목록은 「Training Run 이 질문만으로 그린다」는 뜻이라 지우지 않는다. 그때 head 가 고른 답은 가렸으면 칸째 뺀다
    static List<Map<String, Object>> earlierExchanges(List<DecisionEarlierExchangeDto> exchanges) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (DecisionEarlierExchangeDto x : exchanges) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("question", x.question());
            m.put("answer", x.answer());
            m.put("workflowId", x.workflowId());
            m.values().removeIf(Objects::isNull);
            out.add(m);
        }
        return out;
    }
}
