package com.daquv.quvi.service.workflow;

import com.daquv.quvi.entity.Session;
import com.daquv.quvi.entity.SessionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 대화는 그것을 연 Universe 에서만 새 turn 을 받는다.
 *
 * <p>잠그는 주장: 재배정으로 사람이 다른 Universe 에 서면 옛 session 에 이어 묻는 진입은 거절된다 — 새 turn 이 옛
 * Universe 의 앞 turn 을 LLM 맥락으로 싣고 그 입력이 Trace 에 남아, 지금 Universe 의 Universe Admin 에게 새기 때문이다. 같은 Universe
 * 이거나 Universe 도장이 없는 옛 행은 그대로 잇고, 거절은 session 에 아무것도 쓰지 않는다.
 *
 * Rule: CV-I14
 */
@ExtendWith(MockitoExtension.class)
class SessionTakesTurnsOnlyInItsUniverseTest {

    private static final String USER = "user-1";
    private static final String SESSION_ID = "session-1";
    private static final long OPENED_IN = 10L;
    private static final long NOW_IN = 20L;

    @Mock private SessionRepository sessionRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private SettingService settingService;

    private SessionService service() {
        return new SessionService(sessionRepository, textStoreService, settingService);
    }

    @Test
    void reassignedUserCannotContinueTheOldSession() {
        stubSession(OPENED_IN);
        when(settingService.universeIdOf(USER)).thenReturn(NOW_IN);

        assertThatThrownBy(() -> service().getOrCreate(SESSION_ID, USER, "again"))
                .isInstanceOf(BusinessException.class)
                .extracting("exceptionMessage").isEqualTo(ExceptionMessage.SESSION_UNIVERSE_CHANGED);
        verify(sessionRepository, never()).save(any());
    }

    @Test
    void userWithoutAnyUniverseNowCannotContinueEither() {
        stubSession(OPENED_IN);
        when(settingService.universeIdOf(USER)).thenReturn(null);

        assertThatThrownBy(() -> service().getOrCreate(SESSION_ID, USER, "again"))
                .isInstanceOf(BusinessException.class)
                .extracting("exceptionMessage").isEqualTo(ExceptionMessage.SESSION_UNIVERSE_CHANGED);
    }

    @Test
    void sameUniverseContinues() {
        Session s = stubSession(OPENED_IN);
        when(settingService.universeIdOf(USER)).thenReturn(OPENED_IN);

        assertThat(service().getOrCreate(SESSION_ID, USER, "again")).isSameAs(s);
    }

    @Test
    void sessionWithoutUniverseStampContinues() {
        Session s = stubSession(null);

        assertThat(service().getOrCreate(SESSION_ID, USER, "again")).isSameAs(s);
        verify(settingService, never()).universeIdOf(any());
    }

    private Session stubSession(Long universeId) {
        Session s = Session.builder()
                .sessionId(SESSION_ID).userId(USER).universeId(universeId)
                .sessionStart(LocalDateTime.now()).sessionStatus(SessionStatus.active).build();
        when(sessionRepository.findBySessionId(SESSION_ID)).thenReturn(Optional.of(s));
        return s;
    }
}
