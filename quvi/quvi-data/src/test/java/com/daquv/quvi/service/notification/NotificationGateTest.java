package com.daquv.quvi.service.notification;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.webhook.WebhookSendResult;
import com.daquv.quvi.service.mcp.webhook.WebhookSender;
import com.daquv.quvi.service.mcp.webhook.WebhookTemplate;
import com.daquv.quvi.service.mcp.webhook.WebhookVariables;
import com.daquv.quvi.service.notification.NotificationOutcome.Reason;
import com.daquv.quvi.service.notification.NotificationOutcome.Status;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.util.JsonMappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 알림은 그 Universe 에 이름 붙은 받는 곳에만, 그 받는 곳의 조건이 부른 사람의 신원으로 전부 맞을 때만 나간다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>이름 붙은 받는 곳이 아니면(주소를 넘겨도) 아무 데도 보내지 않고 거절한다.</li>
 *   <li>받는 곳 이름은 대소문자를 가리지 않고 고른다 — 저장할 때 대소문자만 다른 두 이름을 막는 것과 같은 규칙이다.</li>
 *   <li>저장된 설정을 읽지 못하면 받는 곳 이름이 틀렸다고 답하지 않고, 설정을 읽지 못해 보내지 못했다고 거절해 최근 알림에 남긴다.</li>
 *   <li>근거 표에 행이 없으면 보내지 않고 "근거 없음" 거절로 최근 알림에 남긴다.</li>
 *   <li>받는 곳에 저장된 통로가 이 서버에 없으면 예외로 끝나지 않고, 통로를 쓸 수 없다는 거절로 최근 알림에 남긴다.</li>
 *   <li>받는 곳의 조건은 모두 맞아야 보낸다 — 하나라도 맞지 않으면 보류하고 센다.</li>
 *   <li>조건은 SendNotification 을 부른 사람의 신원으로 돈다. 확인하지 못한 조건은 "맞지 않음"이 아니라 "조건 확인 실패"로
 *       보류되고, 보내지 않는다.</li>
 *   <li>처음 요청이 아직 승인되지 않은 조건이 있으면 그 SQL 은 돌지 않고 보류된다.</li>
 *   <li>최근 알림과 장부에는 제목·글·근거 행이 남지 않는다 — 보냄·보류·거절과 그 사유만 남는다.</li>
 *   <li>하루 상한은 받는 곳마다 센다 — 한 받는 곳이 상한에 걸려도 다른 받는 곳은 받는다. KST 날이 바뀌면 다시 센다.</li>
 *   <li>같은 받는 곳에 같은 SQL·같은 행을 중복 판정 기간 안에 다시 보내면 보류하고 센다. 센 수는 그 받는 곳에 다음에 나가는
 *       알림이 싣고, 실은 뒤에는 0 이 된다.</li>
 *   <li>통로가 싣는 행의 상한이 근거 표 최대 행보다 작으면 그 상한에서 끊고 끊겼다고 적는다 — 최근 알림과 부른 쪽의 답에
 *       남는 실은 행 수는 통로로 실제로 나간 행 수다.</li>
 *   <li>통로가 보내지 못하면 그 오류 문구(relay 의 host·port)는 최근 알림에만 남고, 부른 쪽의 답에는 어느 통로가 보내지
 *       못했는지만 간다 — 부른 쪽은 운영자가 아닐 수 있다.</li>
 *   <li>나간 뒤 최근 알림에 남기지 못해도 부른 쪽에는 보냈다고 답한다 — 보내지 않았다고 답하면 다시 불러 두 번 받는다.
 *       잡은 자리는 그대로라 같은 근거를 다시 부르면 중복으로 보류한다.</li>
 *   <li>보내지 못했으면 잡은 자리는 없던 것이다 — 메일 서식을 읽다 실패해도 같은 근거를 다시 부르면 보류되지 않고 나간다.</li>
 * </ul>
 */
class NotificationGateTest {

    private static final Long UNIVERSE = 7L;
    private static final String CALLER = "operator-1";
    private static final String SQL = "SELECT m, amt FROM sales WHERE drop_pct > 15";
    private static final String SUBJECT = "9월 매출 급감 SUBJECT-MARK";
    private static final String TEXT = "A사 매출이 떨어졌습니다 TEXT-MARK";
    private static final String CELL = "ROW-VALUE-MARK";

    private final Map<String, String> store = new HashMap<>();
    private boolean recentWriteFails;
    private String mailFailure;
    private final List<NotificationMessage> outbox = new ArrayList<>();
    private final List<WebhookVariables> webhookOutbox = new ArrayList<>();
    private final List<String> conditionRanAs = new ArrayList<>();
    private final Map<String, NotificationConditionRunner.Check> conditionResults = new HashMap<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-29T01:00:00Z"));
    private NotificationSettingsStore settingsStore;
    private NotificationGate gate;
    private NotificationLedger ledger;
    private NotificationMailStyleStore mailStyleStore;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(eq(TextStoreEntityType.NOTIFICATION), anyString(), anyString()))
                .thenAnswer(inv -> store.get(inv.getArgument(1) + "/" + inv.getArgument(2)));
        doAnswer(inv -> {
            if (recentWriteFails && "recent".equals(inv.getArgument(2))) {
                throw new IllegalStateException("text store unavailable");
            }
            return store.put(inv.getArgument(1) + "/" + inv.getArgument(2), inv.getArgument(3));
        }).when(textStore).write(eq(TextStoreEntityType.NOTIFICATION), anyString(), anyString(), anyString());
        NamedLock lock = new NamedLock(mock(SchedulerLockRepository.class), mock(LeaseService.class),
                mock(PlatformTransactionManager.class)) {
            @Override
            public <T> T inLock(String lockName, Supplier<T> work) {
                return work.get();
            }
        };
        settingsStore = new NotificationSettingsStore(textStore, lock, "", 50, 1440, 0);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(CALLER)).thenReturn(UNIVERSE);
        when(settings.universeIdOf("outsider")).thenReturn(99L);

        NotificationConditionRunner runner = mock(NotificationConditionRunner.class);
        when(runner.check(anyString(), anyString(), any(), anyBoolean())).thenAnswer(inv -> {
            conditionRanAs.add(inv.getArgument(0));
            return conditionResults.getOrDefault((String) inv.getArgument(1), new NotificationConditionRunner.Check(true, 1, false, null));
        });
        NotificationChannel mail = new NotificationChannel() {
            @Override
            public String id() {
                return MailNotificationChannel.ID;
            }

            @Override
            public String notReady() {
                return null;
            }

            @Override
            public void send(NotificationMessage message) throws Exception {
                if (mailFailure != null) throw new Exception(mailFailure);
                outbox.add(message);
            }
        };
        WebhookSender webhookSender = mock(WebhookSender.class);
        when(webhookSender.send(anyString(), any(), any())).thenAnswer(inv -> {
            webhookOutbox.add(inv.getArgument(1));
            return new WebhookSendResult(true, 200, 1, "", null);
        });
        ledger = InMemoryNotificationLedger.create(textStore, lock);
        mailStyleStore = mock(NotificationMailStyleStore.class);
        gate = new NotificationGate(settings, settingsStore, ledger, runner,
                new NotificationSender(List.of(mail, new WebhookChannel(webhookSender))), mailStyleStore, clock);
    }

    private void recipient(String name, String address, NotificationSettings.Condition... conditions) {
        settingsStore.update(UNIVERSE, s -> {
            NotificationSettings.Recipient r = new NotificationSettings.Recipient();
            r.setId("id-" + name);
            r.setName(name);
            r.setChannel(MailNotificationChannel.ID);
            r.setAddresses(new ArrayList<>(List.of(address)));
            r.setConditions(new ArrayList<>(List.of(conditions)));
            s.getRecipients().add(r);
        });
    }

    private static NotificationSettings.Condition approved(String name, String sql) {
        NotificationSettings.Definition d = new NotificationSettings.Definition();
        d.setName(name);
        d.setSql(sql);
        d.setUniverseSourceId(3L);
        NotificationSettings.Condition c = new NotificationSettings.Condition();
        c.setId("c-" + name);
        c.setActive(d);
        return c;
    }

    private static NotificationContent content(String... cells) {
        List<Object[]> rows = new ArrayList<>();
        for (String cell : cells) rows.add(new Object[]{cell, 1200L});
        return new NotificationContent("SendNotification", SUBJECT, TEXT, new NotificationContent.Evidence(SQL,
                List.of("월", "금액"), List.of(false, true), rows, rows.size(), "answer wf-1 #0"));
    }

    @Test
    void unreadableSettingsAreRefusedAsDeliveryFailedNotAsUnknownRecipient() throws Exception {
        recipient("재무팀", "finance@example.com");
        store.put(UNIVERSE + "/settings", "{not json");

        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));

        assertThat(outcome.status()).isEqualTo(Status.REFUSED);
        assertThat(outcome.reason()).isEqualTo(Reason.DELIVERY_FAILED);
        assertThat(outbox).isEmpty();
        List<NotificationLedger.RecentEntry> recent = JsonMappers.DATE_AS_STRING.readValue(store.get(UNIVERSE + "/recent"),
                JsonMappers.DATE_AS_STRING.getTypeFactory().constructCollectionType(List.class,
                        NotificationLedger.RecentEntry.class));
        assertThat(recent).extracting(NotificationLedger.RecentEntry::reason).containsExactly(Reason.DELIVERY_FAILED.code());
    }

    @Test
    void aLongSubjectIsKeptWholeAndLineBreaksBecomeSpaces() {
        recipient("재무팀", "finance@example.com");
        String longSubject = "가".repeat(300);

        gate.send(UNIVERSE, CALLER, "재무팀", new NotificationContent("SendNotification", longSubject + "\n둘째 줄", TEXT,
                content(CELL).evidence()));

        assertThat(outbox).singleElement().satisfies(m -> assertThat(m.subject()).isEqualTo(longSubject + " 둘째 줄"));
    }

    @Test
    void aSubjectChangesOnlyInItsLineBreaksAndATextIsNotTrimmed() {
        recipient("재무팀", "finance@example.com");
        String padded = "  \n\n 입금 알림 \r\n\r\n둘째 줄  ";
        String text = "\n  본문  \n";

        gate.send(UNIVERSE, CALLER, "재무팀", new NotificationContent("SendNotification", padded, text, content(CELL).evidence()));
        gate.send(UNIVERSE, CALLER, "재무팀", new NotificationContent("SendNotification", "  ", TEXT, content("다른 값").evidence()));

        assertThat(outbox).extracting(NotificationMessage::subject).containsExactly("     입금 알림   둘째 줄  ", "  ");
        assertThat(outbox.get(0).text()).isEqualTo(text);
    }

    @Test
    void onlyANamedRecipientOfTheCallersUniverseReceivesAnything() {
        recipient("재무팀", "finance@example.com");

        NotificationOutcome byAddress = gate.send(UNIVERSE, CALLER, "attacker@example.com", content(CELL));
        NotificationOutcome unknown = gate.send(UNIVERSE, CALLER, "영업팀", content(CELL));
        NotificationOutcome outsider = gate.send(UNIVERSE, "outsider", "재무팀", content(CELL));

        assertThat(byAddress.status()).isEqualTo(Status.REFUSED);
        assertThat(byAddress.reason()).isEqualTo(Reason.UNKNOWN_RECIPIENT);
        assertThat(unknown.reason()).isEqualTo(Reason.UNKNOWN_RECIPIENT);
        assertThat(outsider.reason()).isEqualTo(Reason.CALLER_OUTSIDE_UNIVERSE);
        assertThat(outbox).isEmpty();
        assertThat(ledger.recent(UNIVERSE)).extracting(NotificationLedger.RecentEntry::recipientId)
                .containsOnlyNulls();

        NotificationOutcome named = gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));
        assertThat(named.status()).isEqualTo(Status.SENT);
        assertThat(outbox).singleElement().satisfies(m -> {
            assertThat(m.recipients()).containsExactly("finance@example.com");
            assertThat(m.subject()).isEqualTo(SUBJECT);
            assertThat(m.text()).isEqualTo(TEXT);
        });
    }

    @Test
    void aRecipientIsPickedByItsNameIgnoringCase() {
        recipient("Ops", "ops@example.com");

        NotificationOutcome lower = gate.send(UNIVERSE, CALLER, "ops", content(CELL));

        assertThat(lower.status()).isEqualTo(Status.SENT);
        assertThat(outbox).singleElement().satisfies(m -> assertThat(m.recipients()).containsExactly("ops@example.com"));
    }

    @Test
    void anEmptyTableIsRefusedAsNoEvidenceAndRecorded() {
        recipient("재무팀", "finance@example.com");

        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "재무팀", content());

        assertThat(outcome.status()).isEqualTo(Status.REFUSED);
        assertThat(outcome.reason()).isEqualTo(Reason.NO_EVIDENCE);
        assertThat(outbox).isEmpty();
        assertThat(ledger.recent(UNIVERSE)).singleElement().satisfies(e -> {
            assertThat(e.outcome()).isEqualTo("REFUSED");
            assertThat(e.reason()).isEqualTo(Reason.NO_EVIDENCE.code());
            assertThat(e.recipient()).isEqualTo("재무팀");
            assertThat(e.recipientId()).isEqualTo("id-재무팀");
        });
    }

    @Test
    void aRecipientOnAMissingChannelIsRefusedAsChannelNotReadyAndRecorded() {
        settingsStore.update(UNIVERSE, s -> {
            NotificationSettings.Recipient r = new NotificationSettings.Recipient();
            r.setId("id-gone");
            r.setName("옛 통로");
            r.setChannel("gone");
            r.setAddresses(new ArrayList<>(List.of("ops@example.com")));
            s.getRecipients().add(r);
        });

        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "옛 통로", content(CELL));

        assertThat(outcome.status()).isEqualTo(Status.REFUSED);
        assertThat(outcome.reason()).isEqualTo(Reason.CHANNEL_NOT_READY);
        assertThat(outbox).isEmpty();
        assertThat(ledger.recent(UNIVERSE)).singleElement().satisfies(e -> {
            assertThat(e.reason()).isEqualTo(Reason.CHANNEL_NOT_READY.code());
            assertThat(e.recipientId()).isEqualTo("id-gone");
        });
    }

    @Test
    void everyConditionOfTheRecipientMustHold() {
        recipient("재무팀", "finance@example.com",
                approved("drop", "SELECT 1 FROM sales WHERE drop_pct > 15"),
                approved("open", "SELECT 1 FROM calendar WHERE business_day = 1"));
        conditionResults.put("SELECT 1 FROM calendar WHERE business_day = 1", new NotificationConditionRunner.Check(false, 0, false, null));

        NotificationOutcome oneUnmet = gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));

        assertThat(oneUnmet.status()).isEqualTo(Status.HELD);
        assertThat(oneUnmet.reason()).isEqualTo(Reason.CONDITION_NOT_MET);
        assertThat(oneUnmet.detail()).isEqualTo("open");
        assertThat(outbox).isEmpty();

        conditionResults.clear();
        NotificationOutcome allMet = gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));

        assertThat(allMet.status()).isEqualTo(Status.SENT);
        assertThat(allMet.heldReported()).containsEntry(Reason.CONDITION_NOT_MET, 1);
        assertThat(outbox).singleElement().satisfies(m -> assertThat(m.held()).isNotNull());
    }

    @Test
    void aConditionRunsAsTheCallerAndAFailedCheckHoldsInsteadOfSending() {
        recipient("재무팀", "finance@example.com", approved("drop", SQL));
        conditionResults.put(SQL, new NotificationConditionRunner.Check(false, 0, false, "permission denied for table sales"));

        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));

        assertThat(conditionRanAs).containsExactly(CALLER);
        assertThat(outcome.status()).isEqualTo(Status.HELD);
        assertThat(outcome.reason()).isEqualTo(Reason.CONDITION_CHECK_FAILED);
        assertThat(outbox).isEmpty();
    }

    @Test
    void aConditionAwaitingItsFirstApprovalNeverRunsAndHolds() {
        NotificationSettings.Condition pendingOnly = new NotificationSettings.Condition();
        pendingOnly.setId("c-new");
        NotificationSettings.Pending p = new NotificationSettings.Pending();
        p.setChange(NotificationSettings.Change.CREATE);
        p.setName("new");
        p.setSql(SQL);
        pendingOnly.setPending(p);
        recipient("재무팀", "finance@example.com", pendingOnly);

        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));

        assertThat(outcome.reason()).isEqualTo(Reason.CONDITION_AWAITING_APPROVAL);
        assertThat(conditionRanAs).isEmpty();
        assertThat(outbox).isEmpty();
    }

    @Test
    void theDailyCapCountsPerRecipient() {
        settingsStore.update(UNIVERSE, s -> s.setDailyCapPerRecipient(1));
        recipient("재무팀", "finance@example.com");
        recipient("영업팀", "sales@example.com");

        assertThat(gate.send(UNIVERSE, CALLER, "재무팀", content("a")).status()).isEqualTo(Status.SENT);
        NotificationOutcome capped = gate.send(UNIVERSE, CALLER, "재무팀", content("b"));
        NotificationOutcome other = gate.send(UNIVERSE, CALLER, "영업팀", content("b"));

        assertThat(capped.reason()).isEqualTo(Reason.DAILY_CAP);
        assertThat(other.status()).isEqualTo(Status.SENT);
    }

    @Test
    void theSameEvidenceIsHeldWithinTheWindowAndTheNextNotificationReportsIt() {
        recipient("재무팀", "finance@example.com");

        assertThat(gate.send(UNIVERSE, CALLER, "재무팀", content("a")).status()).isEqualTo(Status.SENT);
        clock.advance(Duration.ofHours(1));
        NotificationOutcome held = gate.send(UNIVERSE, CALLER, "재무팀", content("a"));
        assertThat(held.reason()).isEqualTo(Reason.DUPLICATE);
        assertThat(held.lastSentAt()).isEqualTo(Instant.parse("2026-10-29T01:00:00Z"));
        assertThat(held.heldReported()).containsEntry(Reason.DUPLICATE, 1);

        NotificationOutcome changed = gate.send(UNIVERSE, CALLER, "재무팀", content("b"));
        assertThat(changed.status()).isEqualTo(Status.SENT);
        assertThat(changed.heldReported()).containsEntry(Reason.DUPLICATE, 1);
        assertThat(outbox.get(1).held().rows()).hasSize(1);

        clock.advance(Duration.ofHours(25));
        NotificationOutcome afterWindow = gate.send(UNIVERSE, CALLER, "재무팀", content("a"));
        assertThat(afterWindow.status()).isEqualTo(Status.SENT);
        assertThat(afterWindow.heldReported()).isEmpty();
        assertThat(outbox.get(2).held()).isNull();
    }

    @Test
    void aNotificationThatWentOutIsAnsweredAsSentEvenWhenTheRecentLogCannotBeWritten() {
        recipient("재무팀", "finance@example.com");
        recentWriteFails = true;

        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));

        assertThat(outcome.status()).isEqualTo(Status.SENT);
        assertThat(outcome.rows()).isEqualTo(1);
        assertThat(outbox).hasSize(1);
        recentWriteFails = false;
        assertThat(gate.send(UNIVERSE, CALLER, "재무팀", content(CELL)).reason()).isEqualTo(Reason.DUPLICATE);
        assertThat(outbox).hasSize(1);
    }

    @Test
    void aDeliveryErrorStaysInTheRecentLogAndTheCallerGetsOnlyAFixedMessage() {
        recipient("재무팀", "finance@example.com");
        mailFailure = "Couldn't connect to host, port: relay.internal.example, 25; timeout 10000";

        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));

        assertThat(outcome.status()).isEqualTo(Status.REFUSED);
        assertThat(outcome.reason()).isEqualTo(Reason.DELIVERY_FAILED);
        assertThat(outcome.detail()).isEqualTo(NotificationGate.deliveryFailure(MailNotificationChannel.ID))
                .doesNotContain("relay.internal.example");
        assertThat(ledger.recent(UNIVERSE)).singleElement()
                .satisfies(e -> assertThat(e.detail()).contains("relay.internal.example"));
    }

    @Test
    void aFailureBeforeTheSendLeavesNoSlotTaken() {
        settingsStore.update(UNIVERSE, s -> s.setDailyCapPerRecipient(1));
        recipient("재무팀", "finance@example.com");
        when(mailStyleStore.load(UNIVERSE)).thenThrow(new IllegalStateException("db unavailable"));

        NotificationOutcome failed = gate.send(UNIVERSE, CALLER, "재무팀", content("a"));

        assertThat(failed.status()).isEqualTo(Status.REFUSED);
        assertThat(failed.reason()).isEqualTo(Reason.DELIVERY_FAILED);
        assertThat(outbox).isEmpty();

        doReturn(null).when(mailStyleStore).load(UNIVERSE);
        // 같은 근거·하루 상한 1 — 자리가 남았다면 중복이나 상한으로 보류된다.
        assertThat(gate.send(UNIVERSE, CALLER, "재무팀", content("a")).status()).isEqualTo(Status.SENT);
        assertThat(outbox).hasSize(1);
    }

    @Test
    void theDailyCapHoldsUntilTheNextKstDay() {
        settingsStore.update(UNIVERSE, s -> s.setDailyCapPerRecipient(1));
        recipient("재무팀", "finance@example.com");

        assertThat(gate.send(UNIVERSE, CALLER, "재무팀", content("a")).status()).isEqualTo(Status.SENT);
        assertThat(gate.send(UNIVERSE, CALLER, "재무팀", content("b")).reason()).isEqualTo(Reason.DAILY_CAP);
        // 2026-10-29T01:00Z 는 KST 10시 — 14시간 뒤(KST 다음 날 0시)에 날이 바뀐다.
        clock.advance(Duration.ofHours(14));
        NotificationOutcome nextDay = gate.send(UNIVERSE, CALLER, "재무팀", content("c"));
        assertThat(nextDay.status()).isEqualTo(Status.SENT);
        assertThat(nextDay.heldReported()).containsEntry(Reason.DAILY_CAP, 1);
    }

    @Test
    void theRecentLogAndLedgerKeepNoSubjectTextOrRows() throws Exception {
        recipient("재무팀", "finance@example.com");
        gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));          // 보냄
        gate.send(UNIVERSE, CALLER, "재무팀", content(CELL));          // 같은 근거라 보류
        gate.send(UNIVERSE, CALLER, "없는곳", content(CELL));           // 거절

        List<NotificationLedger.RecentEntry> recent = JsonMappers.DATE_AS_STRING.readValue(store.get(UNIVERSE + "/recent"),
                JsonMappers.DATE_AS_STRING.getTypeFactory().constructCollectionType(List.class,
                        NotificationLedger.RecentEntry.class));
        assertThat(recent).extracting(NotificationLedger.RecentEntry::outcome).containsExactly("SENT", "HELD", "REFUSED");
        assertThat(recent).extracting(NotificationLedger.RecentEntry::reason)
                .containsExactly(null, Reason.DUPLICATE.code(), Reason.UNKNOWN_RECIPIENT.code());
        for (Map.Entry<String, String> e : store.entrySet()) {
            if (e.getKey().endsWith("/settings")) continue;
            assertThat(e.getValue()).as(e.getKey()).doesNotContain(SUBJECT, TEXT, CELL, "SUBJECT-MARK", "TEXT-MARK");
        }
    }

    @Test
    void aChannelRowCapBelowTheEvidenceLimitCutsBeforeCountingAndSaysSo() {
        settingsStore.update(UNIVERSE, s -> {
            s.setMaxEvidenceRows(1000);
            NotificationSettings.Recipient r = new NotificationSettings.Recipient();
            r.setId("id-hook");
            r.setName("운영 Webhook");
            r.setChannel(WebhookChannel.ID);
            r.setWebhookAlias("ops-hook");
            s.getRecipients().add(r);
        });
        String[] cells = new String[WebhookTemplate.MAX_ROWS + 150];
        for (int i = 0; i < cells.length; i++) cells[i] = "r" + i;

        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "운영 Webhook", content(cells));

        assertThat(outcome.status()).isEqualTo(Status.SENT);
        assertThat(outcome.rows()).isEqualTo(WebhookTemplate.MAX_ROWS);
        assertThat(outcome.truncated()).isTrue();
        assertThat(webhookOutbox).singleElement().satisfies(v -> {
            assertThat(v.rows()).hasSize(WebhookTemplate.MAX_ROWS);
            assertThat(v.rowCount()).isEqualTo(WebhookTemplate.MAX_ROWS);
            assertThat(v.text()).endsWith("앞 " + WebhookTemplate.MAX_ROWS + "행만 실었습니다.");
        });
        assertThat(ledger.recent(UNIVERSE)).singleElement()
                .satisfies(e -> assertThat(e.rows()).isEqualTo(WebhookTemplate.MAX_ROWS));
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
