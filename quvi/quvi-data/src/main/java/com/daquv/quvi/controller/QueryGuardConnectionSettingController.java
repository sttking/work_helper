package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.queryguard.QueryGuardConnectionSettingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * DbSource 별 게이트 <b>차단 기준</b> API — 운영 UI "풀" 탭 프로브의 저장 경로.
 *
 * <p>⛔ 차단 기준을 {@code application.yml} 전역값으로 되돌리지 말 것 — 유사도 점수 스케일은 그
 * DbSource safe pool 의 크기·다양성에 의존하므로 전역 조정은 근거와 맞지 않고, 조정마다 재배포가 필요해진다.
 * 차단 기준은 값을 고정하지 않는 <b>운영 tunable</b> 이다.</p>
 *
 * <p>노출하는 항목은 <b>둘뿐</b>이다 — 차단 임계와 차단 시작 최소 건수. DbSource 설정 테이블에는 11개 컬럼이
 * 있지만 나머지(타임아웃·gate mode·시간창)는 조정 빈도가 낮고 판단 근거가 이 화면에 없다. 화면에
 * 근거가 있는 것만 화면에서 바꾼다.</p>
 *
 * <p>authz 는 SecurityConfig 의 {@code /query-guard/**} → {@code hasAnyRole("UNIVERSE_ADMIN","SYSTEM_ADMIN")} 위에
 * Universe 게이트를 더한다 — 차단 기준을 바꾸면 그 DbSource 의 차단 게이트가 움직이므로, 호출자가 선 Universe 가
 * 묶은 DbSource 만 다룬다. HTTP 메서드 GET/POST only(CLAUDE.md 전 seam 규약).</p>
 */
@Slf4j
@RestController
@RequestMapping("/query-guard/connection-setting")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardConnectionSettingController {

    private final QueryGuardConnectionSettingService connectionSettingService;
    private final UniverseScopeGuard scopeGuard;

    /** 유효 차단 기준 + DbSource 별 설정 여부 + 공통 기본값. */
    @GetMapping("/{dbConnectionId}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> get(@PathVariable Long dbConnectionId) {
        scopeGuard.requireConnection(dbConnectionId);
        return ResponseEntity.ok(SuccessResponse.success(connectionSettingService.view(dbConnectionId)));
    }

    /**
     * body: {@code {similarityBlockThreshold?, minSafePoolSize?}}.
     *
     * <p><b>키가 있을 때만</b> 그 항목을 반영한다 — 같은 행에 야간 사이클 참여 여부({@code enabled},
     * TUI {@code /db} 소유)가 함께 살고 있어 통째 저장은 그것을 지운다. 값 {@code null} 은 미변경이
     * 아니라 <b>DbSource 별 설정 해제</b>(공통 기본값 복귀)다.</p>
     */
    @PostMapping("/{dbConnectionId}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> save(
            @PathVariable Long dbConnectionId,
            @RequestBody(required = false) Map<String, Object> body) {
        scopeGuard.requireConnection(dbConnectionId);
        return ResponseEntity.ok(SuccessResponse.success(
                connectionSettingService.update(dbConnectionId, body)));
    }
}
