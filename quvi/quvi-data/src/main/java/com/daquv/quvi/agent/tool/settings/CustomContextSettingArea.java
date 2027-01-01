package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Agent 화면의 Universe 소유 custom context — 켜고 끄기와 실릴 자리(ACC-C4: 사람의 카드). 만들기·본문·삭제는 agent 의
 * context 도구가, Semantic Context 는 {@link SemanticContextSettingArea} 가 진다(ACC-C6).
 */
@Component
@RequiredArgsConstructor
public class CustomContextSettingArea implements SettingArea {

    static final String SCREEN = "Agent screen's custom context list";

    // Agent 화면은 Universe Admin 만 열지만 universe 소유 쓰기의 판정은 Semantic Layer Editor 다 — 화면을 못 여는 Editor 가
    // 켜고 끄고 자리를 옮기는 문은 이 카드뿐이라 화면의 문(ADMINS)을 여기 걸면 그 사람에게 문이 없다.
    private static final Set<QuviRole> EDITORS = Collections.unmodifiableSet(EnumSet.of(QuviRole.SL_EDITOR));

    private final AgentCustomContextService service;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "customContext";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.CONTEXT;
    }

    @Override
    public String summary() {
        return "This Branch's operator-owned Memories and Skills other than Semantic Context: turn one on or off "
                + "(turning a Memory on turns off the on Memory sharing its Node), or move where it loads "
                + "(agentTypes, nodes). Rows are keyed by name. Create, text and delete are AddContext, EditContext "
                + "and DeleteContext.";
    }

    @Override
    public String screen() {
        return SCREEN;
    }

    @Override
    public boolean onBranch() {
        return true;
    }

    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    @Override
    public Set<QuviRole> editors() {
        return EDITORS;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.ENABLE, SettingEdit.DISABLE, SettingEdit.UPDATE);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(
                CustomContextAreas.agentTypesField("Unchanged when left out."),
                CustomContextAreas.nodesField("Unchanged when left out. sqlAgent (SQL_AGENT) is refused here: an "
                        + "item loading there is Semantic Context, area semanticContext."));
    }

    @Override
    public Object read(SettingScope scope) {
        guardVersion(scope.versionId());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (AgentCustomContext item : items(scope.versionId())) {
            Map<String, Object> row = CustomContextAreas.row(item, item.getTitle(), false);
            if (SemanticContexts.isItem(item, CustomContextAreas.scopeOf(item))) {
                row.put("semanticContext", true);
            }
            rows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", rows);
        out.put("note", "Items with semanticContext true are changed with area semanticContext. Bodies are read with "
                + "GetContext (on items only).");
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        List<AgentCustomContext> items = items(scope.versionId());
        AgentCustomContext item = target(items, edit.id());
        CustomContextScope current = CustomContextAreas.scopeOf(item);
        Said branch = Said.of("effect.customContext.branch");
        if (!SettingEdit.UPDATE.equals(edit.op())) {
            CustomContextAreas.requireNoValues(edit);
            boolean on = SettingEdit.ENABLE.equals(edit.op());
            CustomContextAreas.requireNotAlready(item, on);
            List<AgentCustomContext> rivals = on ? CustomContextAreas.rivals(item, current, items) : List.of();
            List<String> semantic = rivals.stream()
                    .filter(r -> SemanticContexts.isItem(r, CustomContextAreas.scopeOf(r)))
                    .map(AgentCustomContext::getTitle).toList();
            // 저장(requireNoSemanticContextTurnedOff)이 거절한다 — Semantic Context 의 켜고 끄기는 그 자리 하나다.
            if (!semantic.isEmpty()) {
                throw SettingRefusal.invalid("Turning it on would turn off Semantic Context memory " + semantic
                        + ", which shares its Node; turn that off with area semanticContext first.");
            }
            return SettingPlan.of(item.getTitle(), List.of(CustomContextAreas.onOff(item, on)))
                    .effect(Said.all(branch, rivals.isEmpty() ? null
                            : Said.of("effect.customContext.turnsOff", "titles", CustomContextAreas.titles(rivals))));
        }
        Set<AgentType> types = CustomContextAreas.agentTypes(edit);
        Set<NodeType> nodes = CustomContextAreas.nodes(edit);
        CustomContextScope next = CustomContextAreas.next(current, types, nodes);
        CustomContextAreas.requireFits(item.getKind(), next);
        if (SemanticContexts.isItem(AgentCustomContextOwnerType.UNIVERSE, next)) {
            throw SettingRefusal.invalid("Loading at sqlAgent (SQL_AGENT) makes it Semantic Context, which is placed "
                    + "only with area semanticContext (the Semantic Layer screen's Semantic Context tab).");
        }
        List<AgentCustomContext> overlap = item.isActive() ? CustomContextAreas.rivals(item, next, items) : List.of();
        // Universe 소유는 자리를 옮겨도 다른 memory 를 끄지 않는다 — 겹침만 알리고 무엇을 끌지는 사람이 고른다(ACC-I7b).
        return SettingPlan.of(item.getTitle(), CustomContextAreas.placementChanges(current, types, nodes))
                .effect(Said.all(branch, overlap.isEmpty() ? null : Said.of("effect.customContext.shares", "titles",
                        CustomContextAreas.titles(overlap))));
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        guardVersion(scope.versionId());
        AgentCustomContext item = target(items(scope.versionId()), edit.id());
        if (SettingEdit.UPDATE.equals(edit.op())) {
            service.updateUniverseItemScope(item.getId(), scope.versionId(), CustomContextAreas.agentTypes(edit),
                    CustomContextAreas.nodes(edit));
            AgentCustomContext saved = CustomContextAreas.byName(items(scope.versionId()), item.getTitle(),
                    "custom context");
            return CustomContextAreas.row(saved, saved.getTitle(), false);
        }
        boolean on = SettingEdit.ENABLE.equals(edit.op());
        List<String> turnedOff = service.setUniverseItemActive(item.getId(), scope.versionId(), on);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", item.getTitle());
        out.put("on", on);
        out.put("turnedOff", turnedOff);
        return out;
    }

    private void guardVersion(Long versionId) {
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
    }

    private List<AgentCustomContext> items(Long versionId) {
        return service.list(versionId);
    }

    // 화면의 requireUniverseItem 과 같다 — 지금 Version 의 Universe 소유 목록 안이어야 하고 Semantic Context 는 그 자리로 보낸다.
    private static AgentCustomContext target(List<AgentCustomContext> items, String id) {
        AgentCustomContext item = CustomContextAreas.byName(items, id, "operator-owned custom context on this Version");
        if (SemanticContexts.isItem(item, CustomContextAreas.scopeOf(item))) {
            throw SettingRefusal.invalid("`" + item.getTitle() + "` is Semantic Context: turn it on or off and place "
                    + "it with area semanticContext, as the Semantic Layer screen's Semantic Context tab is its one "
                    + "write place.");
        }
        return item;
    }
}
