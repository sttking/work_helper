package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.CheckpointVersionController;
import com.daquv.quvi.dto.common.BaseResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resources Version 화면 — 모든 항목의 기록을 화면이 그 사람에게 보이는 대로. 읽기만 한다: 되돌리기는 그 항목을 고치는 영역의 op
 * restore 다. 기록의 거르기·정렬·쪽과 한 시점의 모습은 view history({@code ResourcesVersionsView})가 읽는다.
 */
@Component
public class ResourcesVersionsSettingArea implements SettingArea {

    public static final String NAME = "resourcesVersions";

    /** Resources Version 화면을 여는 사람 — 영역을 읽지 않는 Access Admin·Auditor 도 그 기록은 화면처럼 읽는다. */
    public static final Set<QuviRole> READERS = Collections.unmodifiableSet(EnumSet.of(QuviRole.SYSTEM_ADMIN,
            QuviRole.UNIVERSE_ADMIN, QuviRole.ACCESS_ADMIN, QuviRole.AUDITOR));

    // 컨트롤러는 쓸 때 꺼낸다 — 컨트롤러가 기대는 서비스 쪽에서 agent 조립으로 되돌아오는 길이 생겨도 기동이 막히지 않게.
    private final ObjectProvider<CheckpointVersionController> versions;

    public ResourcesVersionsSettingArea(ObjectProvider<CheckpointVersionController> versions) {
        this.versions = versions;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String summary() {
        return "Resources Version of every item, read only: the newest page of the log as the Resources Version "
                + "screen lists it to this person; view history filters, sorts and pages it, or reads the shapes in "
                + "force at a time. Restoring is the op restore of the area that changes the item.";
    }

    @Override
    public String screen() {
        return "Resources Version screen";
    }

    @Override
    public Set<QuviRole> readers() {
        return READERS;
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

    // 화면을 연 첫 쪽 — 화면의 기본값(거르기 없음, 최신순, 50건)으로 같은 요청을 부른다.
    @Override
    public Object read(SettingScope scope) {
        return dataOf(versions.getObject().resources(null, null, null, null, null, null, 0, 50));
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
        return NAME + " is read only; restore an item with op restore of the area that changes it, the entry's id "
                + "being its entry.id.";
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
