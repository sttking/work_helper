package com.daquv.quviagent.license;

import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 인증 없이 열린 {@code /info} 의 {@code license} 칸 — quvi-data 의 {@code /version} 과 같은 모양이다. {@code status} 는 늘 있고,
 * 서비스를 거절하는 동안에도 이 경로는 열려 있어 무엇이 왜 멈췄는지 여기서 본다.
 */
@Component
public class LicenseInfo implements InfoContributor {

    private final DeploymentLicense license;

    public LicenseInfo(DeploymentLicense license) {
        this.license = license;
    }

    @Override
    public void contribute(Info.Builder builder) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("status", license.status());
        license.license().ifPresent(l -> {
            view.put("id", l.id());
            view.put("deployment", l.deployment());
            view.put("expires", l.expires().toString());
            if (l.note() != null) {
                view.put("note", l.note());
            }
        });
        builder.withDetail("license", view);
    }
}
