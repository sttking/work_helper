package com.daquv.quvi.controller;

import com.daquv.quvi.config.filter.ProbePaths;
import com.daquv.quvi.dto.common.ProbeResponse;
import com.daquv.quvi.dto.common.VersionResponse;
import com.daquv.quvi.service.auth.DeploymentLicense;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 살아 있는가·요청을 받을 수 있는가·어느 version 인가. 인증 없이 열리므로 응답은 상태와 빌드 정보(제품 version·태그·커밋),
 * License 의 상태와 칸만 싣는다 — DB 주소·경로·실패 사유·의존 상태를 넣지 않는다.
 *
 * <p>준비는 기동 이관이 끝나고 종료가 시작되지 않았다는 뜻이다({@code ReadinessGateFilter} 와 같은 상태를 읽는다).
 */
@RestController
@RequiredArgsConstructor
public class HealthController {

    private static final String UNKNOWN_VERSION = "unknown";

    private final ApplicationAvailability availability;
    private final ObjectProvider<BuildProperties> buildProperties;
    private final DeploymentLicense deploymentLicense;

    @GetMapping(ProbePaths.LIVE)
    public ResponseEntity<ProbeResponse> live() {
        boolean up = availability.getLivenessState() == LivenessState.CORRECT;
        return respond(up ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE, up ? "UP" : "DOWN");
    }

    // DB·LLM 응답은 재지 않는다 — 일시적 지연이 준비 실패로 읽히면 앞단이 멀쩡한 instance 를 뺀다.
    @GetMapping(ProbePaths.READY)
    public ResponseEntity<ProbeResponse> ready() {
        boolean up = availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC;
        return respond(up ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE, up ? "UP" : "OUT_OF_SERVICE");
    }

    @GetMapping(ProbePaths.VERSION)
    public ResponseEntity<VersionResponse> version() {
        BuildProperties build = buildProperties.getIfAvailable();
        VersionResponse.LicenseView license = VersionResponse.LicenseView.of(deploymentLicense);
        VersionResponse body = build == null
                ? new VersionResponse(UNKNOWN_VERSION, null, null, null, license)
                : new VersionResponse(productVersion(), build.get("release"), build.get("commit"), commitTime(build),
                        license);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private ResponseEntity<ProbeResponse> respond(HttpStatus httpStatus, String status) {
        return ResponseEntity.status(httpStatus).cacheControl(CacheControl.noStore())
                .body(new ProbeResponse(status, productVersion()));
    }

    private static Long commitTime(BuildProperties build) {
        String value = build.get("commitTime");
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String productVersion() {
        BuildProperties build = buildProperties.getIfAvailable();
        return build != null && build.getVersion() != null ? build.getVersion() : UNKNOWN_VERSION;
    }
}
