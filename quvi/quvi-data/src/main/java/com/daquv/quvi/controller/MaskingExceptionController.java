package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sql.mask.MaskingExceptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 부른 사람이 서 있는 Universe 의 Masking Exception. 읽기는 curation reader, 쓰기는 System Admin 이다 — 남의 값을 누가
 * 볼지 넓히는 결정이라서다(문은 SecurityConfig).
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/masking-exceptions")
public class MaskingExceptionController {

    private final MaskingExceptionService service;
    private final SettingService settingService;

    @GetMapping
    public ResponseEntity<SuccessResponse<Map<String, Object>>> get() {
        return ResponseEntity.ok(SuccessResponse.success(
                service.view(service.read(currentUniverseId()), AuthContext.hasRole(QuviRole.SYSTEM_ADMIN))));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<Map<String, Object>>> save(
            @RequestBody Map<String, Map<String, Map<String, String>>> body) {
        MaskingExceptionService.Table saved = service.save(currentUniverseId(),
                body == null ? null : body.get("exceptions"));
        return ResponseEntity.ok(SuccessResponse.success(service.view(saved, true)));
    }

    private Long currentUniverseId() {
        return settingService.requireUniverseIdOf(AuthContext.getCurrentUserId());
    }
}
