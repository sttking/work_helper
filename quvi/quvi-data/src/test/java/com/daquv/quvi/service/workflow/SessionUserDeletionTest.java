package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.entity.ChatMessageRole;
import com.daquv.quvi.chat.service.ChatMessageService;
import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 사용자의 "대화 삭제"는 숨김이지 소거가 아니다.
 *
 * <p>잠그는 주장: 사용자가 이력 목록에서 대화를 지우면 행은 남되 그 사용자의 표면에서만 사라진다 —
 * 목록에서 빠지고, URL 로 직접 와도 없는 것으로 답하고, 그 sessionId 로 새 turn 을 붙일 수 없다.
 * 다른 사용자는 남의 대화를 지울 수 없다. 그리고 숨김의 사실(행위자·시각)이 상태값과 별개로 남고,
 * 삭제 시각은 session 종료 시각과 겸하지 않는다.
 *
 * Rule: CV-I10
 */
class SessionUserDeletionTest extends BaseIntegrationTest {

    @Autowired private SessionService sessionService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private ChatMessageService chatMessageService;

    private static final String OWNER = "owner-" + UUID.randomUUID();
    private static final String STRANGER = "stranger-" + UUID.randomUUID();

    private String kept;
    private String doomed;

    @BeforeEach
    void setUp() {
        kept = save(OWNER, LocalDateTime.now().minusMinutes(2));
        doomed = save(OWNER, LocalDateTime.now().minusMinutes(1));
    }

    @Test
    void deletedSessionLeavesTheListButTheRowStays() {
        sessionService.deleteForUser(doomed, OWNER);

        List<String> listed = sessionService.findForSidebar(OWNER, null, null, PageRequest.of(0, 10))
                .stream().map(Session::getSessionId).toList();
        assertThat(listed).containsExactly(kept);

        Session row = sessionRepository.findBySessionId(doomed).orElseThrow();
        assertThat(row.getSessionStatus()).isEqualTo(SessionStatus.deleted);
    }

    @Test
    void deletedSessionCannotBeOpenedOrContinued() {
        sessionService.deleteForUser(doomed, OWNER);

        assertThatThrownBy(() -> sessionService.getOwnedSession(doomed, OWNER))
                .isInstanceOf(BusinessException.class)
                .extracting("httpStatus").isEqualTo(HttpStatus.NOT_FOUND);
        // 같은 sessionId 로 새 turn 을 붙이는 진입도 끊긴다 — 살아나면 목록과 어긋난다.
        assertThatThrownBy(() -> sessionService.getOrCreate(doomed, OWNER, "again"))
                .isInstanceOf(BusinessException.class)
                .extracting("httpStatus").isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void deletedSessionMessagesAreNotReadByTheOwnerButStayForTheOperatorConsole() {
        chatMessageService.save(OWNER, doomed, ChatMessageRole.USER, "질문");
        sessionService.deleteForUser(doomed, OWNER);

        // 발화 판독을 직접 부르는 호출은 session 진입을 거치지 않는다 — 여기서도 없는 것으로 답해야 한다.
        assertThatThrownBy(() -> chatMessageService.pageOf(OWNER, doomed, 0, 20))
                .isInstanceOf(BusinessException.class)
                .extracting("httpStatus").isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(chatMessageService.allOf(doomed)).hasSize(1);
    }

    @Test
    void strangerCannotDeleteSomeoneElsesSession() {
        assertThatThrownBy(() -> sessionService.deleteForUser(doomed, STRANGER))
                .isInstanceOf(BusinessException.class)
                .extracting("httpStatus").isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(sessionRepository.findBySessionId(doomed).orElseThrow().getSessionStatus())
                .isEqualTo(SessionStatus.active);
    }

    @Test
    void deletingTwiceIsANoop() {
        sessionService.deleteForUser(doomed, OWNER);
        LocalDateTime firstDeletedAt = sessionRepository.findBySessionId(doomed).orElseThrow().getDeletedAt();

        sessionService.deleteForUser(doomed, OWNER);

        Session row = sessionRepository.findBySessionId(doomed).orElseThrow();
        assertThat(row.getSessionStatus()).isEqualTo(SessionStatus.deleted);
        // 두 번째 삭제가 시각을 밀면 "언제 지웠나" 가 마지막 클릭 시각이 된다.
        assertThat(row.getDeletedAt()).isEqualTo(firstDeletedAt);
    }

    @Test
    void deletionRecordsWhoAndWhen() {
        LocalDateTime before = LocalDateTime.now().minusSeconds(1);

        sessionService.deleteForUser(doomed, OWNER);

        Session row = sessionRepository.findBySessionId(doomed).orElseThrow();
        assertThat(row.getDeletedBy()).isEqualTo(OWNER);
        assertThat(row.getDeletedAt()).isNotNull().isAfterOrEqualTo(before);
    }

    @Test
    void deletionDoesNotTouchSessionEnd() {
        // active session 을 지워도 "대화가 끝난 시각" 은 생기지 않는다 — 두 컬럼이 겸하면 지우기 전에
        // 닫혀 있었는지가 사라진다.
        sessionService.deleteForUser(doomed, OWNER);
        assertThat(sessionRepository.findBySessionId(doomed).orElseThrow().getSessionEnd()).isNull();

        // 닫힌 session 을 지우면 close 시각이 그대로 남는다.
        Session closed = sessionRepository.findBySessionId(kept).orElseThrow();
        closed.close();
        sessionRepository.save(closed);
        LocalDateTime closedAt = closed.getSessionEnd();

        sessionService.deleteForUser(kept, OWNER);

        Session row = sessionRepository.findBySessionId(kept).orElseThrow();
        assertThat(row.getSessionEnd()).isEqualTo(closedAt);
        assertThat(row.getDeletedAt()).isNotNull();
    }

    private String save(String userId, LocalDateTime start) {
        String id = UUID.randomUUID().toString();
        sessionRepository.save(Session.builder()
                .sessionId(id).userId(userId).sessionStart(start)
                .sessionStatus(SessionStatus.active).build());
        return id;
    }
}
