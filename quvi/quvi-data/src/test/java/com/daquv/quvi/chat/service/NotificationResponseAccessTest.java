package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.dto.NotificationReportRequest;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResultPageDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowsService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlRowsFileService;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationResponseLink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Notification 응답 링크는 서명이 맞아도 그 Notification 의 Universe 사람만 열 수 있고(보기·행 내려받기·신고 모두).
 * 이 판정 하나가 남의 답에 신고를 올리고 그 답의
 * 행 파일을 받는 유일한 문이라, 빠지거나 순서가 바뀌어도 다른 곳이 막지 않는다.
 *
 * Rule: VOC-A5
 */
class NotificationResponseAccessTest {

    private static final Long UNIVERSE = 7L;
    private static final Long OTHER_UNIVERSE = 8L;
    private static final String INSIDER = "kim";
    private static final String OUTSIDER = "lee";
    private static final String TRIGGER = "trg-1";
    private static final Instant SENT = Instant.parse("2026-11-03T00:00:00Z");

    private final NotificationResponseLink link =
            new NotificationResponseLink(new byte[32], Clock.fixed(SENT, ZoneOffset.UTC), new PublicBaseUrl("https://quvi.example"));
    private final Nl2sqlRowsFileService rowsFileService = mock(Nl2sqlRowsFileService.class);
    private final SettingService settingService = mock(SettingService.class);
    private final List<Object> written = new ArrayList<>();
    private NotificationResponseService service;

    @BeforeEach
    void setUp() {
        when(settingService.universeIdOf(INSIDER)).thenReturn(UNIVERSE);
        when(settingService.universeIdOf(OUTSIDER)).thenReturn(OTHER_UNIVERSE);
        NotificationGate gate = mock(NotificationGate.class);
        when(gate.maxEvidenceRows(anyLong())).thenReturn(20);
        Nl2sqlResultStorageService storage = mock(Nl2sqlResultStorageService.class);
        when(storage.noticedPage(anyString(), anyInt(), anyInt())).thenReturn(new Nl2sqlResultPageDto());
        ChatVocService chatVocService = mock(ChatVocService.class);
        when(chatVocService.createForNotification(any())).thenAnswer(inv -> {
            written.add(inv.getArgument(0));
            return new ChatVocDto(1L, INSIDER, UNIVERSE, null, null, null, null, null, null, null,
                    null, null, false, false, List.of(), null, false);
        });
        service = new NotificationResponseService(link, settingService, gate, storage, chatVocService,
                mock(QuFeedThreadService.class), rowsFileService, mock(Nl2sqlResultRowsService.class),
                new TransactionTemplate(mock(PlatformTransactionManager.class)));
        UserFixtures.setAuthentication(UserFixtures.createUser(INSIDER), Set.of());
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aValidLinkOpenedByAnotherUniversesUserIsRefusedOnEveryDoor() {
        String token = token(TRIGGER);
        UserFixtures.setAuthentication(UserFixtures.createUser(OUTSIDER), Set.of());

        assertThatThrownBy(() -> service.view(token)).satisfies(NotificationResponseAccessTest::isNotAuthorized);
        assertThatThrownBy(() -> service.rows(token, Nl2sqlRowsFileService.CSV))
                .satisfies(NotificationResponseAccessTest::isNotAuthorized);
        assertThatThrownBy(() -> service.report(
                new NotificationReportRequest(token, "값이 틀림", List.of(), List.of(), "내용")))
                .satisfies(NotificationResponseAccessTest::isNotAuthorized);
        assertThat(written).as("거절된 열기는 아무것도 남기지 않는다").isEmpty();
    }

    @Test
    void aCallerWithoutAnIdentityIsRefused() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> service.view(token(TRIGGER))).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isIn(ExceptionMessage.NOT_AUTHENTICATED,
                        ExceptionMessage.NOT_AUTHORIZED));
    }

    private static void isNotAuthorized(Throwable t) {
        assertThat(t).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_AUTHORIZED));
    }

    private String token(String triggerId) {
        String url = link.url(UNIVERSE, "wf-1", 0, 2, "생산팀", "operator", triggerId);
        return url.substring(url.indexOf("?t=") + 3);
    }
}
