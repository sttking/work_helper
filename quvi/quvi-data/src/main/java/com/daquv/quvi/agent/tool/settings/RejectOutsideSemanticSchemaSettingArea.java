package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 이 대화의 Version 이 semantic schema 밖을 읽는 문장을 거부하는가 — 설정 화면의 Version 칸 하나. 저장은 설정 화면과 같은 service 로
 * 이 대화의 Branch 에 간다.
 *
 * <p>함정: 허용으로 바꾸는 카드는 설정 화면이 저장 전에 묻는 경고({@code warn.rejectOutsideSemanticSchema.allow})를 싣는다 — 그 카드를 누르는 것이 화면의
 * 확인이다. EditVersions 의 {@code settings} 인자는 이 칸을 받지 않아, 경고 없이 허용으로 바꾸는 문이 없다.
 */
@Component
@RequiredArgsConstructor
public class RejectOutsideSemanticSchemaSettingArea implements SettingArea {

    static final String NAME = VersionSettingService.REJECT_OUTSIDE_SEMANTIC_SCHEMA;
    static final String REJECT = "reject";
    private static final Set<QuviRole> ANYONE = Collections.unmodifiableSet(EnumSet.allOf(QuviRole.class));

    private final SettingService settings;
    private final VersionWriteGuard writeGuard;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public SettingBundle bundle() {
        return SettingBundle.VERSIONS;
    }

    @Override
    public String summary() {
        return "Whether this conversation's Version refuses a statement that reads outside the semantic schema; the "
                + "same value as ReadVersions area settings shows. Set on this conversation's Branch; changing it also takes a "
                + "Semantic Layer level.";
    }

    @Override
    public String screen() {
        return "Settings screen";
    }

    @Override
    public Set<QuviRole> readers() {
        return ANYONE;
    }

    @Override
    public boolean onBranch() {
        return true;
    }

    @Override
    public Set<String> ops() {
        return Set.of(SettingEdit.SET);
    }

    @Override
    public List<SettingField> fields() {
        return List.of(SettingField.required(REJECT, "boolean").note("true refuses such a statement (the product "
                + "default); false allows it, and that card shows the person the warning the Settings screen asks "
                + "before allowing; null clears it to the product default"));
    }

    @Override
    public Object read(SettingScope scope) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("versionId", scope.versionId());
        m.put(REJECT, settings.loadSettingForEditor(scope.userId(), scope.versionId()).getRejectOutsideSemanticSchema());
        m.put("productDefault", QuviSettingDefaults.REJECT_OUTSIDE_SEMANTIC_SCHEMA);
        return m;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        if (!edit.has(REJECT)) {
            throw SettingRefusal.missing(REJECT + " is required: true, false or null. Nothing was changed.");
        }
        writeGuard.checkWritable(scope.versionId());
        Boolean now = settings.loadSettingForEditor(scope.userId(), scope.versionId()).getRejectOutsideSemanticSchema();
        Boolean next = NotificationAreaValues.bool(edit, REJECT);
        List<ConfirmRequiredData.Change> changes = Objects.equals(now, next) ? List.of()
                : List.of(ConfirmRequiredData.Change.of(REJECT, shown(now), shown(next)));
        boolean allows = !effective(next) && effective(now);
        // 경고는 설정 화면 확인창의 말(settings.agent.rejectOutsideSemanticSchema.confirmOff)에서 물음만 뺀 것 — 둘이 같은 말이어야 한다.
        return SettingPlan.of(Said.of("target.version", "id", scope.versionId()), changes)
                .effect(Said.of("effect.versionSettingOnBranch"))
                .warning(allows ? Said.of("warn.rejectOutsideSemanticSchema.allow") : null);
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        ObjectNode patch = JsonMappers.DEFAULT.createObjectNode();
        Boolean next = NotificationAreaValues.bool(edit, REJECT);
        if (next == null) {
            patch.putNull(NAME);
        } else {
            patch.put(NAME, next);
        }
        settings.updateSettingFields(scope.userId(), patch, scope.versionId());
        return read(scope);
    }

    private static boolean effective(Boolean value) {
        return value == null ? QuviSettingDefaults.REJECT_OUTSIDE_SEMANTIC_SCHEMA : value;
    }

    private static CardValue shown(Boolean value) {
        CardValue word = CardValue.code(REJECT, effective(value));
        return value == null ? CardValue.word("value.productDefaultOf", "value", word.said()) : word;
    }
}
