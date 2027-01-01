package com.daquv.quvi.controller;

import com.daquv.quvi.dto.auth.ApiKeyResponse;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.auth.ApiKeyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * System Admin 한정 API key 운영 REST endpoints.
 *
 * <p>발급(생성)은 server 가 하지 않음 — V2 서명은 공급자 (Daquv) private key 필요. 발급 경로:
 * offline {@code script/sign_api_key.py} → V2 키 + INSERT SQL → DBA 가 고객사 DB 에 실행.
 */
@Slf4j
@RestController
@RequestMapping("/api-keys")
@RequiredArgsConstructor
public class ApiKeyController {

    private final ApiKeyService apiKeyService;

    @GetMapping
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ResponseEntity<SuccessResponse<List<ApiKeyResponse>>> list() {
        return ResponseEntity.ok(SuccessResponse.success(apiKeyService.list()));
    }

    @PostMapping("/{id}/delete")
    @PreAuthorize("hasRole('SYSTEM_ADMIN')")
    public ResponseEntity<SuccessResponse<Void>> revoke(@PathVariable Long id) {
        apiKeyService.revoke(id);
        return ResponseEntity.ok(SuccessResponse.success());
    }
}
