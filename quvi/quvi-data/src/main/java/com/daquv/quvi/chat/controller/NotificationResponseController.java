package com.daquv.quvi.chat.controller;

import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.dto.NotificationReportRequest;
import com.daquv.quvi.chat.dto.NotificationResponseView;
import com.daquv.quvi.chat.service.NotificationResponseService;
import com.daquv.quvi.dto.common.SuccessResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;


/**
 * 알림 메일의 [응답하기] 링크가 여는 자리 — 링크와 요청자 신원을 함께 본다. 판정은 서비스가 단일 소유한다.
 */
@RestController
@RequestMapping("/chat/notification-response")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class NotificationResponseController {

    private final NotificationResponseService service;

    @GetMapping
    public ResponseEntity<SuccessResponse<NotificationResponseView>> view(@RequestParam("t") String token) {
        return ResponseEntity.ok(SuccessResponse.success(service.view(token)));
    }

    /** 근거 답의 행 전부 — GET 이고 응답(신고)을 남기지 않는다. 메일 보안 검사기가 미리 받아 가도 로그인이 막는다. */
    @GetMapping("/rows.{format}")
    public ResponseEntity<StreamingResponseBody> rows(@PathVariable("format") String format,
                                                      @RequestParam("t") String token) {
        return service.rows(token, format).response();
    }

    @PostMapping("/report")
    public ResponseEntity<SuccessResponse<ChatVocDto>> report(@RequestBody NotificationReportRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(service.report(request)));
    }
}
