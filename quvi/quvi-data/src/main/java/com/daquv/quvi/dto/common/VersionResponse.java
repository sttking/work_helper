package com.daquv.quvi.dto.common;

import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.auth.License;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 인증 없이 열린 {@code /version} 의 응답 — 제품 version 과 이 빌드가 나온 자리, 그리고 이 배포의 License.
 *
 * <p>계약: {@code release}(태그) 는 릴리스 빌드에만, {@code commit}·{@code commitTime}(epoch 초) 은 CI 빌드에만,
 * 없는 값은 응답에서 빠진다. {@code license.status} 는 늘 있다(valid·expired·missing·invalid·development) — 서비스를 거절하는
 * 동안에도 이 경로는 열려 있어 무엇이 왜 멈췄는지 여기서 본다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record VersionResponse(String version, String release, String commit, Long commitTime, LicenseView license) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LicenseView(String status, String id, String deployment, String expires, String note) {

        public static LicenseView of(DeploymentLicense deployment) {
            License license = deployment.license().orElse(null);
            return license == null ? new LicenseView(deployment.status(), null, null, null, null)
                    : new LicenseView(deployment.status(), license.id(), license.deployment(),
                            license.expires().toString(), license.note());
        }
    }
}
