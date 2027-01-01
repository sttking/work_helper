package com.daquv.quvi.chat.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.starterquestion.StarterQuestionChatDto;
import com.daquv.quvi.service.starterquestion.StarterQuestionChatViewService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 빈 채팅 화면이 읽는 목록 — 브라우저 채널 하나만 읽으므로 chat 표면에 산다(꺼진 배포에는 없다).
 * 문항 자체는 chat 것이 아니라 범위 것이라 저장·편집은 {@code chat} 밖에 있다.
 *
 * <p><b>읽기만 있다</b> — 저작은 범위 아래의 운영자 표면이다
 * ({@code /universes/{universeId}/starter-questions}).
 *
 * <p>대상 범위를 인자로 받지 않는다. 요청이 실어 온 범위를 읽으면 남의 범위 문항을 보게 된다.
 *
 * <p>읽을 때마다 gold 를 새로 뽑는다 — [다른 질문] 은 이 경로를 다시 부르는 것이 전부다.
 */
@RestController
@RequestMapping("/chat/starter-questions")
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class StarterQuestionController {

    private final StarterQuestionChatViewService chatViewService;

    @GetMapping
    public ResponseEntity<SuccessResponse<StarterQuestionChatDto>> mine() {
        return ResponseEntity.ok(SuccessResponse.success(chatViewService.forCaller()));
    }
}
