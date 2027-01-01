package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.dto.ChatMessageDto;
import com.daquv.quvi.chat.entity.ChatMessage;
import com.daquv.quvi.chat.entity.ChatMessageRole;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.repository.ChatMessageRepository;
import com.daquv.quvi.chat.service.ChatMessageService;
import com.daquv.quvi.chat.service.ChatTextStoreService;
import com.daquv.quvi.repository.StartupCorrectionRepository;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 발화의 철회 시각과 그 발화가 여는 turn 이 브라우저 채널 text store 칸에서 발화 행의 컬럼으로 옮겨질 때, 배포에
 * 남아 있던 값은 기동 한 번으로 그 발화의 행에 같은 값으로 서고(빈 철회 칸은 철회가 아니다), 옛 칸은 남지 않으며, 새 코드가 먼저 적은
 * 철회 시각은 덮이지 않고, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class ChatMessageRetractionColumnsMigrationTest extends BaseIntegrationTest {

    private static final LocalDateTime OLD_AT = LocalDateTime.of(2026, 11, 1, 9, 30, 15);
    private static final LocalDateTime NEW_AT = LocalDateTime.of(2026, 11, 20, 8, 0, 5);

    private final String session = "chat-retract-mig-" + UUID.randomUUID();

    @Autowired private ChatMessageRetractionColumnsMigration migration;
    @Autowired private ChatTextStoreService chatTextStoreService;
    @Autowired private ChatMessageRepository chatMessageRepository;
    @Autowired private ChatMessageService chatMessageService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(ChatMessageRetractionColumnsMigration.MARKER_ID);
    }

    @Test
    void storedValuesLandOnTheirOwnMessagesRowAndTheOldPiecesAreGone() {
        Long question = newMessage(ChatMessageRole.USER);
        Long answer = newMessage(ChatMessageRole.AGENT);
        Long blank = newMessage(ChatMessageRole.USER);
        Long plain = newMessage(ChatMessageRole.AGENT);
        old(question, ChatMessageRetractionColumnsMigration.RETRACTED_AT_FIELD, OLD_AT.toString());
        old(answer, ChatMessageRetractionColumnsMigration.RETRACTED_AT_FIELD, OLD_AT.toString());
        old(blank, ChatMessageRetractionColumnsMigration.RETRACTED_AT_FIELD, " ");
        old(question, ChatMessageRetractionColumnsMigration.OPENS_TURN_FIELD, "wf-opened");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        Map<Long, String> retracted = retractedAtById();
        assertThat(retracted.get(question)).isEqualTo(OLD_AT.toString());
        assertThat(retracted.get(answer)).isEqualTo(OLD_AT.toString());
        assertThat(retracted.get(blank)).isNull();
        assertThat(retracted.get(plain)).isNull();
        assertThat(chatMessageRepository.findById(question).map(ChatMessage::getOpensTurnWorkflowId))
                .contains("wf-opened");
        for (Long id : List.of(question, answer, blank)) {
            assertThat(oldValue(id, ChatMessageRetractionColumnsMigration.RETRACTED_AT_FIELD)).isNull();
        }
        assertThat(oldValue(question, ChatMessageRetractionColumnsMigration.OPENS_TURN_FIELD)).isNull();
        assertThat(startupCorrections.existsById(ChatMessageRetractionColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aRetractionTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        Long written = newMessage(ChatMessageRole.USER);
        Long late = newMessage(ChatMessageRole.USER);
        chatMessageRepository.markRetracted(List.of(written), NEW_AT);
        old(written, ChatMessageRetractionColumnsMigration.RETRACTED_AT_FIELD, OLD_AT.toString());

        migration.run(null);
        old(late, ChatMessageRetractionColumnsMigration.RETRACTED_AT_FIELD, OLD_AT.toString());
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        Map<Long, String> retracted = retractedAtById();
        assertThat(retracted.get(written)).isEqualTo(NEW_AT.toString());
        assertThat(retracted.get(late)).isNull();
    }

    private Long newMessage(ChatMessageRole role) {
        return chatMessageRepository.saveAndFlush(ChatMessage.builder().sessionId(session).role(role).build())
                .getMessageId();
    }

    private void old(Long messageId, String field, String value) {
        chatTextStoreService.write(ChatTextStoreEntityType.MESSAGE, String.valueOf(messageId), field, value);
    }

    private String oldValue(Long messageId, String field) {
        return chatTextStoreService.read(ChatTextStoreEntityType.MESSAGE, String.valueOf(messageId), field);
    }

    private Map<Long, String> retractedAtById() {
        return chatMessageService.allOf(session).stream()
                .filter(m -> m.retractedAt() != null)
                .collect(Collectors.toMap(ChatMessageDto::messageId, ChatMessageDto::retractedAt));
    }
}
