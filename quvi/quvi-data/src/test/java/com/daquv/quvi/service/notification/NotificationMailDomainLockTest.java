package com.daquv.quvi.service.notification;

import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.dto.notification.NotificationMailRequest;
import com.daquv.quvi.dto.notification.NotificationRecipientRequest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.notification.NotificationOutcome.Reason;
import com.daquv.quvi.service.notification.NotificationOutcome.Status;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 허용 도메인이 차 있으면 메일 알림은 그 도메인 안의 주소에만 간다. 받는 곳에 밖의 주소를 저장할 수 없고,
 * 잠그기 전에 저장된 받는 곳으로 가는 알림은 한 통도 보내지 않고 거절한다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>도메인은 정확히 같아야 한다 — 하위 도메인은 따로 적어야 하고, 대소문자·IDN 표기만 다른 것은 같다.</li>
 *   <li>목록이 비면 제한이 없다.</li>
 *   <li>밖의 주소가 든 받는 곳은 저장되지 않는다.</li>
 *   <li>잠그기 전에 저장된 받는 곳은 보낼 때 "허용 도메인 밖 주소"로 거절되고, 안의 주소에도 나가지 않는다. 설정 화면은 보내기
 *       전에 그 받는 곳과 밖의 도메인을 보인다.</li>
 *   <li>참조(Cc)·숨은 참조(Bcc)에도 같은 잠금이 걸린다 — 밖의 주소는 저장되지 않고, 잠그기 전에 저장된 것이면 거절된다.</li>
 *   <li>"이름 &lt;a@b.com&gt;" 꼴과 a@b.com 은 같은 주소라, 두 칸에 나뉘어 있으면 저장되지 않는다.</li>
 *   <li>허용 도메인 칸 없이 저장한 SMTP 설정은 잠금을 그대로 둔다. 빈 목록을 저장해야 풀린다.</li>
 *   <li>SMTP 설정을 env 로 되돌려도 잠금은 남는다.</li>
 *   <li>저장된 허용 도메인을 읽지 못하는 동안은 빈 목록으로 제한을 풀 수 없다 — 화면에는 읽지 못했다고 싣고, 도메인을 하나라도 넣어
 *       다시 저장해야 고쳐진다.</li>
 * </ul>
 */
class NotificationMailDomainLockTest {

    private static final Long UNIVERSE = 7L;
    private static final String CALLER = "operator-1";

    private final Map<String, String> rows = new HashMap<>();
    private final Map<Long, UniverseConfig> configRows = new HashMap<>();
    private final List<NotificationMessage> outbox = new ArrayList<>();
    private NotificationMailSettings mailSettings;
    private NotificationSettingsStore settingsStore;
    private NotificationSettingsService service;
    private NotificationGate gate;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(anyEntity(), anyString(), anyString()))
                .thenAnswer(inv -> rows.get(inv.getArgument(0) + "/" + inv.getArgument(1) + "/" + inv.getArgument(2)));
        doAnswer(inv -> rows.put(inv.getArgument(0) + "/" + inv.getArgument(1) + "/" + inv.getArgument(2),
                inv.getArgument(3))).when(textStore).write(anyEntity(), anyString(), anyString(), anyString());
        when(textStore.deleteByField(anyEntity(), anyString(), anyString())).thenAnswer(inv -> rows.remove(
                inv.getArgument(0) + "/" + inv.getArgument(1) + "/" + inv.getArgument(2)) != null);
        NamedLock lock = new NamedLock(mock(SchedulerLockRepository.class), mock(LeaseService.class),
                mock(PlatformTransactionManager.class)) {
            @Override
            public <T> T inLock(String lockName, Supplier<T> work) {
                return work.get();
            }
        };
        SecretCipher cipher = new SecretCipher(Base64.getEncoder().encodeToString(new byte[32]), false);
        mailSettings = new NotificationMailSettings(UniverseConfigRows.inMemory(configRows), cipher,
                true, "localhost", 25, "", "", false, "q@daquv.com");
        mailSettings.save("admin", new NotificationMailRequest(true, "localhost", 25, null, null, false,
                "q@daquv.com", List.of("Daquv.com")));

        MailNotificationChannel mail = new MailNotificationChannel(mailSettings, null, null) {
            @Override
            public void send(NotificationMessage message) {
                outbox.add(message);
            }
        };
        NotificationSender sender = new NotificationSender(List.of(mail));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE);
        settingsStore = new NotificationSettingsStore(textStore, lock, "", 50, 1440, 0);
        NotificationLedger ledger = InMemoryNotificationLedger.create(textStore, lock);
        NotificationConditionRunner runner = mock(NotificationConditionRunner.class);
        McpServerVersionService mcp = mock(McpServerVersionService.class);
        when(mcp.catalog()).thenReturn(new McpServerVersionService.Catalog(false, List.of()));
        service = new NotificationSettingsService(settings, settingsStore, ledger, runner, sender, mailSettings, mcp,
                mock(DbSourceService.class), mock(UniverseSourceRepository.class),
                mock(NotificationMailStyleStore.class));
        gate = new NotificationGate(settings, settingsStore, ledger, runner, sender, mock(NotificationMailStyleStore.class));
    }

    private static TextStoreEntityType anyEntity() {
        return any(TextStoreEntityType.class);
    }

    private static NotificationContent content() {
        return new NotificationContent("SendNotification", "점검", "글", new NotificationContent.Evidence("SELECT 1",
                List.of("v"), List.of(true), List.<Object[]>of(new Object[]{1L}), 1, "answer wf-1 #0"));
    }

    private static NotificationRecipientRequest mailTo(String... addresses) {
        return new NotificationRecipientRequest("재무팀", null, "mail", List.of(addresses), null);
    }

    @Test
    void theDomainMustMatchExactlyIgnoringCaseAndIdnSpelling() {
        List<String> allowed = NotificationMailDomains.normalized(List.of("Daquv.COM", "@webcash.co.kr", "한국.kr"));
        assertThat(allowed).containsExactly("daquv.com", "webcash.co.kr", "xn--3e0b707e.kr");

        assertThat(NotificationMailDomains.outside(allowed, List.of("a@daquv.com", "김 <b@DAQUV.com>", "c@한국.kr")))
                .isNull();
        assertThat(NotificationMailDomains.outside(allowed, List.of("a@daquv.com", "x@mail.daquv.com")))
                .contains("mail.daquv.com");
        assertThat(NotificationMailDomains.outside(allowed, List.of("x@gmail.com"))).contains("gmail.com");
        assertThat(NotificationMailDomains.outside(allowed, List.of("not-an-address"))).isNotNull();
        assertThat(NotificationMailDomains.outside(List.of(), List.of("x@gmail.com"))).isNull();

        assertThatThrownBy(() -> NotificationMailDomains.normalized(List.of("*.daquv.com")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NotificationMailDomains.normalized(List.of("daquv")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> NotificationMailDomains.normalized(List.of("a@daquv.com")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRecipientWithAnAddressOutsideCannotBeSaved() {
        // 거절은 허용 도메인을 함께 싣는다 — 고칠 사람이 메일 통로 탭에 가지 않고 읽는다.
        assertThatThrownBy(() -> service.saveRecipient(CALLER, null, mailTo("a@daquv.com", "x@gmail.com")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("허용 도메인(daquv.com) 밖의 주소입니다: gmail.com");
        assertThat(service.view(CALLER).recipients()).isEmpty();

        service.saveRecipient(CALLER, null, mailTo("a@daquv.com"));
        assertThat(service.view(CALLER).recipients()).singleElement()
                .satisfies(r -> assertThat(r.getAddresses()).containsExactly("a@daquv.com"));
    }

    @Test
    void aRecipientSavedBeforeTheLockIsRefusedAndNobodyReceives() {
        settingsStore.update(UNIVERSE, s -> {
            NotificationSettings.Recipient r = new NotificationSettings.Recipient();
            r.setId("r1");
            r.setName("재무팀");
            r.setChannel(MailNotificationChannel.ID);
            r.setAddresses(new ArrayList<>(List.of("a@daquv.com", "x@gmail.com")));
            r.setConditions(new ArrayList<>());
            s.getRecipients().add(r);
        });

        assertThat(service.view(CALLER).outsideDomains()).containsExactly(Map.entry("r1", List.of("gmail.com")));

        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "재무팀", content());

        assertThat(outcome.status()).isEqualTo(Status.REFUSED);
        assertThat(outcome.reason()).isEqualTo(Reason.ADDRESS_NOT_ALLOWED);
        assertThat(outcome.detail()).contains("gmail.com").doesNotContain("x@");
        assertThat(outbox).isEmpty();
    }

    @Test
    void ccAndBccAreLockedLikeTheRecipientsAndCarriedToTheChannel() {
        assertThatThrownBy(() -> service.saveRecipient(CALLER, null, new NotificationRecipientRequest("재무팀", null,
                "mail", List.of("a@daquv.com"), List.of("x@gmail.com"), null, null, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.saveRecipient(CALLER, null, new NotificationRecipientRequest("재무팀", null,
                "mail", List.of("a@daquv.com"), null, List.of("x@gmail.com"), null, null)))
                .isInstanceOf(BusinessException.class);
        assertThat(service.view(CALLER).recipients()).isEmpty();

        service.saveRecipient(CALLER, null, new NotificationRecipientRequest("재무팀", null, "mail",
                List.of("a@daquv.com"), List.of("b@daquv.com"), List.of("sender@daquv.com"), null, null));
        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "재무팀", content());

        assertThat(outcome.status()).isEqualTo(Status.SENT);
        assertThat(outbox).singleElement().satisfies(m -> {
            assertThat(m.recipients()).containsExactly("a@daquv.com");
            assertThat(m.cc()).containsExactly("b@daquv.com");
            assertThat(m.bcc()).containsExactly("sender@daquv.com");
        });
    }

    @Test
    void anAddressInTwoOfToCcBccIsRefused() {
        assertThatThrownBy(() -> service.saveRecipient(CALLER, null, new NotificationRecipientRequest("재무팀", null,
                "mail", List.of("a@daquv.com"), null, List.of("A@daquv.com"), null, null)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void theSameAddressWrittenWithADisplayNameIsStillTheSameAddress() {
        assertThatThrownBy(() -> service.saveRecipient(CALLER, null, new NotificationRecipientRequest("재무팀", null,
                "mail", List.of("a@daquv.com"), null, List.of("이름 <A@daquv.com>"), null, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.saveRecipient(CALLER, null, mailTo("a@daquv.com", "이름 <a@daquv.com>")))
                .isInstanceOf(BusinessException.class);
        assertThat(service.view(CALLER).recipients()).isEmpty();
    }

    @Test
    void aBccSavedBeforeTheLockIsRefusedAndNobodyReceives() {
        settingsStore.update(UNIVERSE, s -> {
            NotificationSettings.Recipient r = new NotificationSettings.Recipient();
            r.setId("r1");
            r.setName("재무팀");
            r.setChannel(MailNotificationChannel.ID);
            r.setAddresses(new ArrayList<>(List.of("a@daquv.com")));
            r.setBccAddresses(new ArrayList<>(List.of("x@gmail.com")));
            r.setConditions(new ArrayList<>());
            s.getRecipients().add(r);
        });

        assertThat(service.view(CALLER).outsideDomains()).containsExactly(Map.entry("r1", List.of("gmail.com")));
        assertThat(gate.send(UNIVERSE, CALLER, "재무팀", content()).reason()).isEqualTo(Reason.ADDRESS_NOT_ALLOWED);
        assertThat(outbox).isEmpty();
    }

    @Test
    void aSaveWithoutTheFieldKeepsTheLockUntilAnEmptyListIsSaved() {
        NotificationMailRequest keep = new NotificationMailRequest(true, "smtp.example.com", 587, null, null, false,
                "q@daquv.com", null);
        mailSettings.save("admin", keep);
        assertThat(mailSettings.current().allowedDomains()).containsExactly("daquv.com");

        mailSettings.save("admin", new NotificationMailRequest(true, "smtp.example.com", 587, null, null, false,
                "q@daquv.com", List.of("webcash.co.kr")));
        assertThat(mailSettings.current().allowedDomains()).containsExactly("webcash.co.kr");
        mailSettings.save("admin", keep);
        assertThat(mailSettings.current().allowedDomains()).containsExactly("webcash.co.kr");

        mailSettings.save("admin", new NotificationMailRequest(true, "smtp.example.com", 587, null, null, false,
                "q@daquv.com", List.of()));
        assertThat(mailSettings.current().allowedDomains()).isEmpty();
        service.saveRecipient(CALLER, null, mailTo("x@gmail.com"));
    }

    @Test
    void revertingTheSmtpSettingsToEnvKeepsTheLock() {
        mailSettings.clear();

        assertThat(mailSettings.view(true).source()).isEqualTo("env");
        assertThat(mailSettings.current().allowedDomains()).containsExactly("daquv.com");
        assertThatThrownBy(() -> service.saveRecipient(CALLER, null, mailTo("x@gmail.com")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void anUnreadableDomainListCannotBeLiftedByAnEmptySave() {
        deploymentRow().setNotificationMailAllowedDomains("{not json");
        NotificationMailRequest lift = new NotificationMailRequest(true, "smtp.example.com", 587, null, null, false,
                "q@daquv.com", List.of());

        assertThat(mailSettings.view(true).allowedDomainsUnreadable()).isTrue();
        assertThatThrownBy(() -> mailSettings.save("admin", lift)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> mailSettings.saveDomains(List.of())).isInstanceOf(BusinessException.class);
        assertThat(deploymentRow().getNotificationMailAllowedDomains()).isEqualTo("{not json");
        assertThat(mailSettings.view(true).host()).isEqualTo("localhost");

        mailSettings.save("admin", new NotificationMailRequest(true, "smtp.example.com", 587, null, null, false,
                "q@daquv.com", null));
        assertThat(deploymentRow().getNotificationMailAllowedDomains()).isEqualTo("{not json");

        mailSettings.save("admin", new NotificationMailRequest(true, "smtp.example.com", 587, null, null, false,
                "q@daquv.com", List.of("daquv.com")));
        assertThat(mailSettings.view(true).allowedDomainsUnreadable()).isFalse();
        assertThat(mailSettings.current().allowedDomains()).containsExactly("daquv.com");
    }

    private UniverseConfig deploymentRow() {
        return configRows.get(UniverseConfig.DEPLOYMENT_ROW_ID);
    }
}
