package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.common.VersionResponse;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 이 배포의 License — 상태 경로의 {@code license} 와 같은 값에 기한까지 남은 날을 더한다. 읽기만 한다: License 를 바꿔 넣는 것은
 * 배포 서버의 일이다.
 *
 * <p>계약: License 가 서비스를 거절하는 동안(만료·없음·틀림)은 이 읽기도 관문({@code LicenseGateFilter})이 그 거절 문구로 답한다 —
 * 여기까지 와서 돌려주는 status 는 valid 와 development 뿐이다.
 */
@Component
public class LicenseSettingArea implements SettingArea {

    static final String NAME = "license";

    private final DeploymentLicense license;

    public LicenseSettingArea(DeploymentLicense license) {
        this.license = license;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String summary() {
        return "This deployment's license, read only: status (valid, or development on a development build serving "
                + "without one), id, deployment, expires (its last day, YYYY-MM-DD in Asia/Seoul), note and daysLeft "
                + "(0 on the last day); a field without a value is left out. It is replaced on the deployment server.";
    }

    @Override
    public String screen() {
        return "License screen";
    }

    // web_quvi 의 API Key 화면을 열던 사람 — License 를 바꿔 넣는 것은 System Admin 의 일이고, MCP 안내의 License 줄도 그 사람의 것이다.
    @Override
    public Set<QuviRole> readers() {
        return SYSTEM_ADMINS;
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
        ObjectNode out = JsonMappers.DEFAULT.valueToTree(VersionResponse.LicenseView.of(license));
        license.daysLeft().ifPresent(days -> out.put("daysLeft", days));
        return out;
    }

    @Override
    public SettingPlan plan(SettingScope scope, SettingEdit edit) {
        throw SettingRefusal.invalid(NAME + " is read only; the license is replaced on the deployment server.");
    }

    @Override
    public Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets) {
        throw SettingRefusal.invalid(NAME + " is read only; the license is replaced on the deployment server.");
    }
}
