package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatRetractionDto;
import com.daquv.quvi.chat.entity.ChatMessage;
import com.daquv.quvi.chat.entity.ChatMessageRole;
import com.daquv.quvi.chat.repository.ChatMessageRepository;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.workflow.SessionService;
import com.daquv.quvi.service.workflow.TurnRetractionService;
import com.daquv.quvi.util.InListChunks;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 한 발화부터 아래를 걷어낸다 — 사용자가 옛 질문을 고칠 때의 앞 절반이다. 뒤 절반(고친 문장을
 * 다시 묻는 것)은 여느 발화와 같은 길로 가므로 여기 없다.
 *
 * <p>왜 "수정" 이라는 창구가 따로 없는가: 질문을 고치는 일은 <b>자르기 + 새로 묻기</b>다. 둘을
 * 한 창구로 묶으면 실행을 시작하는 자리가 둘이 되고, 그 둘은 취소·첨부·재개 분기를 각자 다시
 * 구현하게 된다.
 *
 * <p>걷어내는 곳이 둘인 것이 이 클래스의 전부다 — 화면에 보인 발화({@code quvi_chat_message})와
 * 다음 turn 의 맥락이 재구성되는 실행 이력({@code quvi_workflow})은 다른 자리에 산다. 하나만
 * 끊으면 화면에서 사라진 대화를 모델이 계속 기억하거나, 그 반대가 된다.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Transactional
public class ChatRetractionService {

    private final ChatMessageRepository chatMessageRepository;
    private final SessionService sessionService;
    private final TurnRetractionService turnRetractionService;
    private final WorkflowRepository workflowRepository;

    /**
     * @param messageId 여기부터 <b>포함해서</b> 아래 전부를 철회한다. <b>사용자 발화여야 한다</b> — 되물음에 답한 말이나 보탠
     *                  말이어도 된다(그 turn 은 질문만 맥락에 남는다)
     * @throws BusinessException 남의 대화이거나 이미 지운 대화면 — 자르기는 대화를 열 수 있는
     *                           사람만 할 수 있다. 답변을 가리키면 거절한다
     */
    public ChatRetractionDto retractFrom(String userId, Long messageId) {
        ChatMessage cut = chatMessageRepository.findById(messageId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND, "message not found"));
        sessionService.getOwnedSession(cut.getSessionId(), userId);
        // 답변을 기준점으로 삼으면 두 저장소의 창이 어긋난다: 답변은 제 turn 이 시작된 뒤에
        // 기록되므로 그 turn 은 창 밖에 남고, 화면에서만 답이 사라진 채 모델은 계속 기억한다.
        // 질문이 기준일 때만 두 창이 같은 자리에서 닫힌다.
        if (cut.getRole() != ChatMessageRole.USER) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "잘라내기의 기준은 사용자 질문이다");
        }

        List<ChatMessage> all =
                chatMessageRepository.findBySessionIdOrderByCreatedAtAscMessageIdAsc(cut.getSessionId());
        // 이미 자른 자리를 다시 누르면 앞서 걷어낸 turn 이 맥락에서 빠져 있어 속한 turn 을 잘못 짚는다 — 자리의 표시로 거른다.
        boolean alreadyCut = cut.getRetractedAt() != null;
        List<Long> tail = tailFrom(all, messageId);
        int messages = mark(tail);
        LocalDateTime turnsFrom = turnsFrom(cut);
        int turns = turnRetractionService.retractFrom(cut.getSessionId(), turnsFrom);
        // 되물음에 답한 말·보탠 말은 제 turn 이 시작된 뒤에 기록돼 위 창 밖이다 — 그 turn 은 질문만 남기고 거둔다. 제 turn 의
        // 시작이 표시된 질문(Conversation Trigger)은 여는 말이라 위 창이 그 turn 을 이미 통째로 걷었다.
        if (!alreadyCut && turnsFrom.equals(cut.getCreatedAt())) {
            turns += turnRetractionService.retractOwningTurn(cut.getSessionId(), cut.getCreatedAt(),
                    nextAt(all, messageId), followsUserUtterance(all, messageId));
        }

        log.info("대화 잘라내기 - sessionId={}, fromMessageId={}, messages={}, turns={}",
                cut.getSessionId(), messageId, messages, turns);
        return new ChatRetractionDto(cut.getSessionId(), messages, turns);
    }

    /**
     * 실행 이력 쪽 창의 시작. 보통은 기준 발화의 시각이다 — 여는 질문은 제 turn 의 실행보다 먼저 기록된다. 제 turn 이 끝난 뒤에야
     * 기록된 질문(Conversation Trigger 가 연 대화)은 표시된 turn 의 시작이 더 이르니 그것부터 자른다. 이른 쪽을 고르므로 표시가
     * 잘못 붙어도 시각으로 자를 때보다 덜 자르지는 않는다.
     */
    private LocalDateTime turnsFrom(ChatMessage cut) {
        String opensTurn = cut.getOpensTurnWorkflowId();
        if (opensTurn == null || opensTurn.isBlank()) {
            return cut.getCreatedAt();
        }
        return workflowRepository.findByWorkflowId(opensTurn)
                .filter(w -> cut.getSessionId().equals(w.getSessionId()))
                .map(Workflow::getWorkflowStart)
                .filter(start -> start != null && start.isBefore(cut.getCreatedAt()))
                .orElse(cut.getCreatedAt());
    }

    private static LocalDateTime nextAt(List<ChatMessage> all, Long messageId) {
        for (int i = 0; i < all.size() - 1; i++) {
            if (messageId.equals(all.get(i).getMessageId())) {
                return all.get(i + 1).getCreatedAt();
            }
        }
        return null;
    }

    private static boolean followsUserUtterance(List<ChatMessage> all, Long messageId) {
        for (int i = 1; i < all.size(); i++) {
            if (messageId.equals(all.get(i).getMessageId())) {
                return all.get(i - 1).getRole() == ChatMessageRole.USER;
            }
        }
        return false;
    }

    /** 화면이 그리는 차례 그대로 자른다 — 시각이 아니라 <b>자리</b>로 끊어야 같은 초에 남은 두 발화가 갈리지 않는다. */
    private static List<Long> tailFrom(List<ChatMessage> all, Long messageId) {
        List<Long> tail = new ArrayList<>();
        boolean reached = false;
        for (ChatMessage m : all) {
            if (!reached && messageId.equals(m.getMessageId())) {
                reached = true;
            }
            if (reached) {
                tail.add(m.getMessageId());
            }
        }
        return tail;
    }

    /** 이미 철회된 발화는 건너뛴다 — 두 번 잘라도 최초 철회 시각이 남는다. */
    private int mark(List<Long> messageIds) {
        LocalDateTime now = LocalDateTime.now();
        int marked = 0;
        for (List<Long> chunk : InListChunks.split(messageIds)) {
            marked += chatMessageRepository.markRetracted(chunk, now);
        }
        return marked;
    }
}
