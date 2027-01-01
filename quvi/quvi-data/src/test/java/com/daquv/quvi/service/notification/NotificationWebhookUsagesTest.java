package com.daquv.quvi.service.notification;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.webhook.WebhookUsageSource;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — Webhook 의 [쓰는 곳] 에 Notification 이 내는 줄: 그 Alias 를 통로로 고른 받는 곳만, Universe 마다
 * Universe 이름을 붙여 한 줄씩, 마지막으로 저장한 사람과 최근 알림에 남은 마지막 보냄 시각(호스트 시간대와 무관하게 KST)과
 * 함께. 메일 받는 곳과 다른 Alias 를 고른 받는 곳은 나오지 않는다. 마지막 보냄은 받는 곳 이름을 바꾼 뒤에도, 대소문자를 달리
 * 불러 남은 옛 줄에서도 같은 받는 곳의 것을 찾는다.
 *
 * Rule: MC-C10
 */
class NotificationWebhookUsagesTest {

    private final Map<String, String> text = new HashMap<>();
    private NotificationSettingsStore settings;
    private NotificationLedger ledger;
    private NotificationWebhookUsages usages;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(eq(TextStoreEntityType.NOTIFICATION), anyString(), anyString()))
                .thenAnswer(inv -> text.get(inv.getArgument(1) + "/" + inv.getArgument(2)));
        doAnswer(inv -> text.put(inv.getArgument(1) + "/" + inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(eq(TextStoreEntityType.NOTIFICATION), anyString(), anyString(), anyString());
        NamedLock lock = new NamedLock(mock(SchedulerLockRepository.class), mock(LeaseService.class),
                mock(PlatformTransactionManager.class)) {
            @Override
            public <T> T inLock(String lockName, Supplier<T> work) {
                return work.get();
            }
        };
        settings = new NotificationSettingsStore(textStore, lock, "", 50, 1440, 0);
        ledger = InMemoryNotificationLedger.create(textStore, lock);
        UniverseRepository universes = mock(UniverseRepository.class);
        List<Universe> both = List.of(universe(1L, "영업"), universe(2L, "재무"));
        when(universes.findAll()).thenReturn(both);
        usages = new NotificationWebhookUsages(universes, settings, ledger);
    }

    @Test
    void listsEachRecipientThatPicksTheAliasPerUniverse() {
        recipient(1L, "영업팀", WebhookChannel.ID, "ops-hook", "kim");
        recipient(1L, "메일팀", MailNotificationChannel.ID, null, "kim");
        recipient(2L, "재무팀", WebhookChannel.ID, "ops-hook", "lee");
        recipient(2L, "다른팀", WebhookChannel.ID, "other-hook", "lee");
        Instant sentAt = Instant.parse("2026-10-29T01:00:00Z");
        ledger.sent(2L, "id-재무팀", new NotificationLedger.Attempt("SendNotification", "lee", "재무팀", null, sentAt), 3);

        List<WebhookUsageSource.Usage> rows = usages.usagesOf("ops-hook");

        assertThat(rows).extracting(WebhookUsageSource.Usage::source, WebhookUsageSource.Usage::name,
                        WebhookUsageSource.Usage::owner)
                .containsExactly(
                        tuple("Notification", "영업 · 영업팀", "kim"),
                        tuple("Notification", "재무 · 재무팀", "lee"));
        assertThat(rows.get(0).lastSentAt()).isNull();
        assertThat(rows.get(1).lastSentAt()).isEqualTo(LocalDateTime.of(2026, 10, 29, 10, 0));
        assertThat(usages.usagesOf("unused-hook")).isEmpty();
    }

    @Test
    void findsTheLastSendOfARecipientRenamedOrCalledInAnotherCase() {
        recipient(2L, "재무팀", WebhookChannel.ID, "ops-hook", "lee");
        recipient(2L, "Ops", WebhookChannel.ID, "ops-hook", "lee");
        ledger.sent(2L, "id-재무팀", new NotificationLedger.Attempt("SendNotification", "lee", "재무팀", null,
                Instant.parse("2026-10-29T01:00:00Z")), 3);
        settings.update(2L, s -> s.recipientById("id-재무팀").setName("재무본부"));
        // 받는 곳 id 를 남기기 전의 줄 — 부른 쪽이 넘긴 글자 그대로다.
        text.put("2/" + NotificationLedger.RECENT, text.get("2/" + NotificationLedger.RECENT).replace("[",
                "[{\"at\":\"2026-10-29T00:00:00Z\",\"recipient\":\"ops\",\"outcome\":\"SENT\"},"));

        List<WebhookUsageSource.Usage> rows = usages.usagesOf("ops-hook");

        assertThat(rows).extracting(WebhookUsageSource.Usage::name, WebhookUsageSource.Usage::lastSentAt)
                .containsExactly(
                        tuple("재무 · 재무본부", LocalDateTime.of(2026, 10, 29, 10, 0)),
                        tuple("재무 · Ops", LocalDateTime.of(2026, 10, 29, 9, 0)));
    }

    private void recipient(Long universeId, String name, String channel, String alias, String by) {
        settings.update(universeId, s -> {
            NotificationSettings.Recipient r = new NotificationSettings.Recipient();
            r.setId("id-" + name);
            r.setName(name);
            r.setChannel(channel);
            r.setWebhookAlias(alias);
            if (alias == null) r.setAddresses(new ArrayList<>(List.of("team@example.com")));
            r.setUpdatedBy(by);
            s.getRecipients().add(r);
        });
    }

    private static Universe universe(Long id, String name) {
        Universe u = mock(Universe.class);
        when(u.getUniverseId()).thenReturn(id);
        when(u.getName()).thenReturn(name);
        return u;
    }
}
