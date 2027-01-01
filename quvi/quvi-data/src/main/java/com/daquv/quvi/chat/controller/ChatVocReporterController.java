package com.daquv.quvi.chat.controller;

import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.dto.ChatVocPageDto;
import com.daquv.quvi.chat.dto.ChatVocReplyRequest;
import com.daquv.quvi.chat.dto.ChatVocSeenRequest;
import com.daquv.quvi.chat.service.ChatVocService;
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

import java.util.Map;

/**
 * 신고자 본인의 신고 표면. 운영자 큐와 <b>다른 자리</b>다 — 저쪽은 범위 전체를 역할로 열고
 * 여기는 요청자가 낸 것만 연다.
 *
 * <p>운영자 표면과 클래스를 나눠 둔 이유: 한 클래스에 문턱이 다른 매핑이 섞이면 어느 줄이 어느
 * 문턱인지가 클래스 밖에만 적히게 된다. 그러면 여기 조회를 하나 더하는 것이 조용히 낮은 문턱을
 * 물려받는 일이 된다.
 */
@RestController
@RequestMapping("/chat/voc/mine")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class ChatVocReporterController {

    private final ChatVocService chatVocService;

    /** {@code page} 는 0-based. */
    @GetMapping
    public ResponseEntity<SuccessResponse<ChatVocPageDto>> myVocs(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(SuccessResponse.success(chatVocService.myVocs(
                ChatPaging.page(page), ChatPaging.size(size))));
    }

    @GetMapping("/awaiting-count")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> countAwaiting() {
        return ResponseEntity.ok(SuccessResponse.success(
                Map.of("count", chatVocService.countMyAwaiting())));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SuccessResponse<ChatVocDto>> myVoc(@PathVariable Long id) {
        return ResponseEntity.ok(SuccessResponse.success(chatVocService.myVoc(id)));
    }

    @PostMapping("/{id}/reply")
    public ResponseEntity<SuccessResponse<Void>> reply(@PathVariable Long id,
                                                       @RequestBody ChatVocReplyRequest request) {
        chatVocService.reply(id, request.reply());
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/{id}/seen")
    public ResponseEntity<SuccessResponse<Void>> markSeen(@PathVariable Long id,
                                                          @RequestBody(required = false) ChatVocSeenRequest request) {
        chatVocService.markSeen(id, request == null ? null : request.answeredAt());
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> withdraw(@PathVariable Long id) {
        chatVocService.withdraw(id);
        return ResponseEntity.ok(SuccessResponse.success());
    }
}
