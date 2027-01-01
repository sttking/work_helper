package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.log.LogIngestRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.log.LogSourceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 다른 서비스(web_quvi)가 자기 로그를 quvi-data 로 push 하는 내부 엔드포인트.
 * quvi→web_quvi 는 방화벽 차단이라 pull 불가 → web_quvi 가 열린 방향(web_quvi→quvi)으로 push.
 *
 * <p>인증은 기존 API key 경로 그대로 (Bearer + X-Quvi-User-Id) — SecurityConfig 의 매처가
 * API key 로 선 호출만 통과시킨다. session·token 호출은 403.
 */
@RestController
@RequestMapping("/internal/logs")
@RequiredArgsConstructor
public class LogIngestController {

    private final LogSourceService logSourceService;

    @PostMapping("/ingest")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> ingest(
            @RequestBody LogIngestRequest request) {
        int accepted = logSourceService.ingest(request.sourceName(), request.lines());
        if (accepted < 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "unknown or non-PUSH log source: " + request.sourceName());
        }
        return ResponseEntity.ok(SuccessResponse.success(Map.of("accepted", accepted)));
    }
}
