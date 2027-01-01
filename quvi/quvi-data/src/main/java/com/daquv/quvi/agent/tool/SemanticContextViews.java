package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.agent.tool.CodeMappingReadHandler.dataOf;

import java.util.List;
import java.util.Map;

import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.service.tool.ToolResponse;

/**
 * ListContexts area semanticContext 의 view — Semantic Layer 화면의 Semantic Context 탭이 읽는 목록을 화면과 같은 컨트롤러로 대화의
 * Version 에서 읽는다. 영역의 값은 켜고 끄는 데 필요한 줄만 싣는다.
 */
public class SemanticContextViews implements SettingAreaPart {

    static final String ITEMS = "items";

    private final SemanticLayerController semanticLayer;

    public SemanticContextViews(SemanticLayerController semanticLayer) {
        this.semanticLayer = semanticLayer;
    }

    @Override
    public String area() {
        return "semanticContext";
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(ITEMS, "Every Semantic Context Memory and Skill with its body in full, "
                + "whether it is on, the Semantic Layer names it cites and what cites it (citedBy), and whether the "
                + "SQL agent receives them (applicability). Turned-off items are listed.", List.of()));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            throw new ReadToolResponse.Rejected(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        return ReadToolResponse.read(view, offset, () -> dataOf(semanticLayer.getSemanticContext(versionId)));
    }
}
