package com.daquv.quvi.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.prospector.ProspectorReads;
import com.daquv.quvi.dto.prospector.ProspectorSettings.Overlay;
import com.daquv.quvi.dto.prospector.ProspectorSettings.View;
import com.daquv.quvi.dto.prospector.ProspectorSettings.UniverseDefault;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.prospector.ProspectorReadsService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;

import lombok.RequiredArgsConstructor;

/**
 * Prospector 화면의 창구 — 이 Universe 에서 읽은 목록, Universe 기본값과 부르는 Universe Admin 이 자기 turn 에 채운 항목.
 * 두 설정은 사람이 책임지는 쓰기라 외부 API 가 없다 — agent 는 같은 service 를 {@code prospector}·{@code prospectorOverlay}
 * 설정 영역의 확인 카드로 부른다.
 *
 * <p>Universe 는 부르는 사람의 신원에서만 유도한다 — 남의 Universe 기본값이나 남의 항목을 고르는 인자가 없다.
 */
@RestController
@RequestMapping("/prospector")
@RequiredArgsConstructor
public class ProspectorController {

    private final ProspectorSettingsService settingsService;
    private final ProspectorReadsService readsService;
    private final SettingService settingService;

    @GetMapping("/settings")
    public ResponseEntity<SuccessResponse<View>> settings() {
        return ResponseEntity.ok(SuccessResponse.success(view(requireUniverseAdmin())));
    }

    @PostMapping("/settings/universe")
    public ResponseEntity<SuccessResponse<View>> saveUniverseDefault(@RequestBody UniverseDefault body) {
        String userId = requireUniverseAdmin();
        settingsService.saveDefault(settingService.requireUniverseIdOf(userId), body);
        return ResponseEntity.ok(SuccessResponse.success(view(userId)));
    }

    @PostMapping("/settings/mine")
    public ResponseEntity<SuccessResponse<View>> saveMine(@RequestBody(required = false) Overlay body) {
        String userId = requireUniverseAdmin();
        settingsService.saveOverlay(userId, settingService.requireUniverseIdOf(userId), body);
        return ResponseEntity.ok(SuccessResponse.success(view(userId)));
    }

    /** @param result READ·FAILED·SKIPPED, 비우면 전부. @param days 0 이면 기간 없이 */
    @GetMapping("/reads")
    public ResponseEntity<SuccessResponse<ProspectorReads.Page>> reads(
            @RequestParam(required = false) ProspectorReads.Result result,
            @RequestParam(defaultValue = "7") int days,
            @RequestParam(required = false) String asker,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        String userId = requireUniverseAdmin();
        return ResponseEntity.ok(SuccessResponse.success(
                readsService.list(settingService.requireUniverseIdOf(userId), result, days, asker, page, size)));
    }

    private View view(String userId) {
        UniverseDefault universeDefault = settingsService.readDefault(settingService.requireUniverseIdOf(userId));
        return new View(universeDefault, settingsService.readOverlay(userId),
                settingsService.resolve(userId, universeDefault));
    }

    // Universe Admin 의 일이다 — System Admin 은 그 일을 한다.
    private static String requireUniverseAdmin() {
        QuviUserDetails details = AuthContext.getCurrentUserDetails();
        if (details == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED);
        }
        AuthContext.requireUniverseAdminAccess();
        return details.getUserId();
    }
}
