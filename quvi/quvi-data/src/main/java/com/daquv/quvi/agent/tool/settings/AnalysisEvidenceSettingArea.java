package com.daquv.quvi.agent.tool.settings;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.daquv.quvi.config.security.QuviRole;

/**
 * Analysis Evidence 화면 — 한 Semantic Layer 항목이 어느 답에 후보로 올랐고 실제로 쓰였는지의 기록. 항목을 다듬는 근거라 읽기만
 * 한다. 어느 발화를 읽는지는 읽는 service 가 부른 사람의 Universe 와 역할로 정한다.
 */
@Component
public class AnalysisEvidenceSettingArea implements SettingArea {

    public static final String NAME = "analysisEvidence";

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
        return "Analysis Evidence, read only: which answers had a Semantic Table, Expression or Join as a candidate, "
                + "looked it up, selected and used it — the evidence for refining the Semantic Layer. Read it with a "
                + "view.";
    }

    @Override
    public String screen() {
        return "Analysis Evidence screen";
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
        return new LinkedHashMap<String, Object>();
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
        return NAME + " is read only; it records how answers used the Semantic Layer and changes nothing.";
    }
}
