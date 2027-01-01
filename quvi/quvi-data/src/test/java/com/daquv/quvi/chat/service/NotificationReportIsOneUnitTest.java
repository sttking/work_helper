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
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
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
 * Purpose: invariant — 알림 메일의 링크로 올린 신고는 VOC 등록과 그 알림의 QuFeed Issue 댓글이 한 트랜잭션이다. 댓글이 실패하면
 * VOC 도 남지 않아, 실패를 보고 다시 누른 신고가 같은 답에 VOC 를 둘 남기지 않는다.
 *
 * Rule: VOC-A5
 */
class NotificationReportIsOneUnitTest {

    private static final Long UNIVERSE = 7L;
    private static final String REPORTER = "kim";
    private static final Instant SENT = Instant.parse("2026-11-03T00:00:00Z");

    private final NotificationResponseLink link =
            new NotificationResponseLink(new byte[32], Clock.fixed(SENT, ZoneOffset.UTC), new PublicBaseUrl("https://quvi.example"));
    private final RecordingTransactions transactions = new RecordingTransactions();
    private final ChatVocService chatVocService = mock(ChatVocService.class);
    private final QuFeedThreadService quFeedThreads = mock(QuFeedThreadService.class);
    // 각 쓰기가 불린 때 열려 있던 트랜잭션의 번호 — 0 이면 트랜잭션 밖이다.
    private final List<Integer> vocWrittenIn = new ArrayList<>();
    private final List<Integer> commentWrittenIn = new ArrayList<>();
    private NotificationResponseService service;
    private String token;

    @BeforeEach
    void setUp() {
        SettingService settingService = mock(SettingService.class);
        when(settingService.universeIdOf(REPORTER)).thenReturn(UNIVERSE);
        NotificationGate gate = mock(NotificationGate.class);
        when(gate.maxEvidenceRows(anyLong())).thenReturn(20);
        Nl2sqlResultStorageService storage = mock(Nl2sqlResultStorageService.class);
        when(storage.noticedPage(anyString(), anyInt(), anyInt())).thenReturn(new Nl2sqlResultPageDto());
        when(chatVocService.createForNotification(any())).thenAnswer(inv -> {
            vocWrittenIn.add(transactions.open);
            return new ChatVocDto(31L, REPORTER, UNIVERSE, null, null, null, null, null, null, null,
                    null, null, false, false, List.of(), null, false);
        });
        when(quFeedThreads.respondToNotification(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    commentWrittenIn.add(transactions.open);
                    return 1L;
                });
        service = new NotificationResponseService(link, settingService, gate, storage, chatVocService,
                quFeedThreads,
                mock(Nl2sqlRowsFileService.class), mock(Nl2sqlResultRowsService.class),
                new TransactionTemplate(transactions));
        UserFixtures.setAuthentication(UserFixtures.createUser(REPORTER), Set.of());
        String url = link.url(UNIVERSE, "wf-1", 0, 2, "생산팀", "operator", null);
        token = url.substring(url.indexOf("?t=") + 3);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void VOC_등록과_QuFeed_댓글은_같은_트랜잭션에서_함께_커밋된다() {
        ChatVocDto voc = service.report(report());

        assertThat(voc.id()).isEqualTo(31L);
        assertThat(vocWrittenIn).singleElement().isNotEqualTo(0);
        assertThat(commentWrittenIn).isEqualTo(vocWrittenIn);
        assertThat(transactions.committed).isEqualTo(vocWrittenIn);
        assertThat(transactions.rolledBack).isEmpty();
    }

    @Test
    void QuFeed_댓글이_실패하면_VOC_등록도_되돌린다() {
        when(quFeedThreads.respondToNotification(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "응답이 비었습니다."));

        assertThatThrownBy(() -> service.report(report())).isInstanceOf(BusinessException.class);

        assertThat(vocWrittenIn).singleElement().isNotEqualTo(0);
        assertThat(transactions.rolledBack).isEqualTo(vocWrittenIn);
        assertThat(transactions.committed).isEmpty();
    }

    private NotificationReportRequest report() {
        return new NotificationReportRequest(token, "값이 틀림", List.of(), List.of(), "LOT A123 은 이미 출하됨");
    }

    // 트랜잭션마다 번호를 매기고, 어느 번호가 커밋·되돌림으로 끝났는지 남긴다.
    private static final class RecordingTransactions extends AbstractPlatformTransactionManager {
        int open;
        int next;
        final List<Integer> committed = new ArrayList<>();
        final List<Integer> rolledBack = new ArrayList<>();

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            open = ++next;
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            committed.add(open);
            open = 0;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rolledBack.add(open);
            open = 0;
        }
    }
}
