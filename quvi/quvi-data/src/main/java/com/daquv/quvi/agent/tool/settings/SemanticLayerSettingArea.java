package com.daquv.quvi.agent.tool.settings;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quvi.config.security.QuviRole;

/**
 * Semantic Layer 탐색기가 읽는 것 — Version 의 모든 항목(보이지 않는 컬럼·id 포함)과 그것들이 서로 부르는 관계, 원본 DB 의 주석,
 * 쓰는 중인 Masking Format·Encryption 의 미리보기. 읽기만 한다: 고치는 것은 EditTable·EditColumn 같은 편집 도구다. 기록은
 * view({@code SemanticLayerViews})가 읽는다.
 */
@Component
public class SemanticLayerSettingArea implements SettingArea {

    public static final String NAME = "semanticLayer";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.SEMANTIC_LAYER;
    }

    @Override
    public String summary() {
        return "The Semantic Layer screen's explorer, read only: every Semantic Table, Semantic Column of any "
                + "visibility, Expression and Join of this Version with the ids the screen edits by, what references "
                + "what, the comments the source database holds, and previews of a Masking Format or Encryption "
                + "being written. Read it with a view.";
    }

    @Override
    public String screen() {
        return "Semantic Layer screen";
    }

    @Override
    public Set<QuviRole> readers() {
        return QuviRole.CURATION_READERS;
    }

    @Override
    public Set<QuviRole> editors() {
        return Set.of();
    }

    @Override
    public Set<String> ops() {
        return Set.of();
    }

    @Override
    public List<SettingField> fields() {
        return List.of();
    }

    @Override
    public Object read(SettingScope scope) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("versionId", scope.versionId());
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        throw SettingRefusal.invalid(readOnly());
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        throw SettingRefusal.invalid(readOnly());
    }

    private static String readOnly() {
        return NAME + " is read only; change a Semantic Table, Column, Expression or Join with EditTable, EditColumn, "
                + "AddExpression and the other edit tools.";
    }
}
