package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.sl.SemanticContextListDto;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticContextQueryService;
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
 * Semantic Layer 화면 Semantic Context 탭의 켜고 끄기와 실릴 자리 — 그 탭과 같은 Semantic Context 진입을 부른다. 만들기·본문·
 * 이름·삭제는 agent 의 context 도구가 같은 Branch 에 쓴다.
 */
@Component
@RequiredArgsConstructor
public class SemanticContextSettingArea implements SettingArea {

    static final String SCREEN = "Semantic Layer screen's Semantic Context tab";

    // 화면의 쓰기 문(SecurityConfig)은 Universe Admin·System Admin 도 열지만 Branch 쓰기 판정이 Editor 만 통과시킨다 — 이
    // 영역의 쓰기는 늘 Branch 위라, 누를 수 없는 사람에게 카드를 세우지 않도록 Editor 로 둔다.
    private static final Set<QuviRole> EDITORS = Collections.unmodifiableSet(EnumSet.of(QuviRole.SL_EDITOR));

    private final AgentCustomContextService service;
    private final SemanticContextQueryService queryService;
    private final ContextVersionResolver versionResolver;
    private final UniverseScopeGuard scopeGuard;

    @Override
    public String name() {
        return "semanticContext";
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.CONTEXT;
    }

    @Override
    public String summary() {
        return "This Branch's Semantic Context (operator-owned Memories and Skills loading at NL2SQL's sqlAgent): "
                + "turn one on or off, or add Nodes it also loads at (agentTypes, nodes; sqlAgent stays). Rows are "
                + "keyed by name. Create, text, rename and delete are AddContext, EditContext and DeleteContext.";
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
                CustomContextAreas.agentTypesField("Must keep NL2SQL. Unchanged when left out."),
                CustomContextAreas.nodesField("Must keep SQL_AGENT (sqlAgent): without it the item is no longer "
                        + "Semantic Context. Unchanged when left out."));
    }

    @Override
    public Object read(SettingScope scope) {
        Long versionId = versionResolver.resolve(scope.versionId());
        scopeGuard.requireVersion(versionId);
        SemanticContextListDto list = queryService.list(versionId);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (SemanticContextListDto.Item i : list.items()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", i.title());
            row.put("kind", i.kind());
            row.put("on", i.active());
            row.put(CustomContextAreas.AGENT_TYPES, i.agentTypes());
            row.put(CustomContextAreas.NODES, i.nodes());
            if (i.when() != null) {
                row.put("when", i.when());
            }
            List<String> broken = i.citations() == null ? List.of() : i.citations().stream()
                    .filter(c -> !"LIVE".equals(c.status())).map(c -> c.name() + " (" + c.status() + ")").toList();
            if (!broken.isEmpty()) {
                row.put("citationProblems", broken);
            }
            rows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", rows);
        if (list.applicability() != null) {
            out.put("sqlAgentHasSlot", list.applicability().slot());
            out.put("sqlAgentHasSkillTool", list.applicability().skillLinked());
        }
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        Long versionId = versionResolver.resolve(scope.versionId());
        List<AgentCustomContext> universe = universe(versionId);
        AgentCustomContext item = target(universe, edit.id());
        CustomContextScope current = CustomContextAreas.scopeOf(item);
        Said branch = Said.of("effect.semanticContext.onBranch");
        if (!SettingEdit.UPDATE.equals(edit.op())) {
            CustomContextAreas.requireNoValues(edit);
            boolean on = SettingEdit.ENABLE.equals(edit.op());
            CustomContextAreas.requireNotAlready(item, on);
            List<AgentCustomContext> rivals = on ? CustomContextAreas.rivals(item, current, universe) : List.of();
            List<String> outside = rivals.stream()
                    .filter(r -> !SemanticContexts.isItem(r, CustomContextAreas.scopeOf(r)))
                    .map(AgentCustomContext::getTitle).toList();
            // 저장(setSemanticContextActive)이 거절한다 — 이 자리는 Semantic Context 밖의 memory 에 닿지 않는다.
            if (!outside.isEmpty()) {
                throw SettingRefusal.invalid("Turning it on would turn off memory " + outside + ", which is not "
                        + "Semantic Context; turn that off with area customContext first.");
            }
            return SettingPlan.of(item.getTitle(), List.of(CustomContextAreas.onOff(item, on)))
                    .effect(Said.all(branch, rivals.isEmpty() ? null : Said.of("effect.semanticContext.turnsOff",
                            "titles", CustomContextAreas.titles(rivals))));
        }
        Set<AgentType> types = CustomContextAreas.agentTypes(edit);
        Set<NodeType> nodes = CustomContextAreas.nodes(edit);
        CustomContextScope next = CustomContextAreas.next(current, types, nodes);
        CustomContextAreas.requireFits(item.getKind(), next);
        if (!SemanticContexts.isItem(AgentCustomContextOwnerType.UNIVERSE, next)) {
            throw SettingRefusal.invalid("Dropping NL2SQL or SQL_AGENT would make it no longer Semantic Context, "
                    + "which this tab refuses; an instruction for other Nodes only is a separate item (AddContext).");
        }
        return SettingPlan.of(item.getTitle(), CustomContextAreas.placementChanges(current, types, nodes))
                .effect(branch);
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        Long versionId = versionResolver.resolve(scope.versionId());
        scopeGuard.requireVersion(versionId);
        AgentCustomContext item = target(universe(versionId), edit.id());
        if (SettingEdit.UPDATE.equals(edit.op())) {
            // 본문(body)이 null 이면 이름·본문·적용 조건은 그대로다 — 자리만 고친다.
            service.editSemanticContext(item.getId(), versionId, null, null, null,
                    CustomContextAreas.agentTypes(edit), CustomContextAreas.nodes(edit));
            AgentCustomContext saved = target(universe(versionId), item.getTitle());
            return CustomContextAreas.row(saved, saved.getTitle(), false);
        }
        boolean on = SettingEdit.ENABLE.equals(edit.op());
        List<String> turnedOff = service.setSemanticContextActive(item.getId(), versionId, on);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", item.getTitle());
        out.put("on", on);
        out.put("turnedOff", turnedOff);
        return out;
    }

    private List<AgentCustomContext> universe(Long versionId) {
        return service.list(versionId);
    }

    private static AgentCustomContext target(List<AgentCustomContext> universe, String id) {
        List<AgentCustomContext> semantic = universe.stream()
                .filter(i -> SemanticContexts.isItem(i, CustomContextAreas.scopeOf(i))).toList();
        boolean elsewhere = id != null && semantic.stream().noneMatch(i -> AgentCustomContextService.titleKey(
                i.getTitle()).equals(AgentCustomContextService.titleKey(id))) && universe.stream().anyMatch(
                i -> AgentCustomContextService.titleKey(i.getTitle()).equals(AgentCustomContextService.titleKey(id)));
        if (elsewhere) {
            throw SettingRefusal.invalid("`" + id.strip() + "` is not Semantic Context (it does not load at sqlAgent): "
                    + "use area customContext, as the Agent screen is where it is changed.");
        }
        return CustomContextAreas.byName(semantic, id, "Semantic Context on this Version");
    }
}
