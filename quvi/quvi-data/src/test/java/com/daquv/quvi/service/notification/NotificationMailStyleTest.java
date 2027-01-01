package com.daquv.quvi.service.notification;

import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.dto.notification.NotificationMailStyleRequest;
import com.daquv.quvi.dto.notification.NotificationRecipientRequest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.mcp.McpServerVersionService;
import com.daquv.quvi.service.atrest.SecretCipher;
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
 * Purpose: invariant — 알림 메일의 표·글 모양은 그 Universe 의 메일 서식을 따르고, 메일 서식은 메일 글의 style 허용 목록 안의
 * 선언만 싣는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>허용 목록 밖 선언이 하나라도 든 메일 서식은 저장되지 않고, 거절 사유가 그 선언을 짚는다.</li>
 *   <li>저장된 칸에 허용 목록 밖 선언이 들어 있어도 메일에는 실리지 않고 그 칸은 기본 서식으로 나간다.</li>
 *   <li>저장한 서식은 표·열 이름 칸·칸·글·표 제목의 style 에 기본 서식 뒤로 실리고, 숫자 열의 오른쪽 정렬은 그 뒤에 선다.
 *       비운 칸은 기본 서식이고, 전부 비우면 메일이 기본 서식 그대로다.</li>
 *   <li>메일 서식이 있어도 표의 값과 열 이름은 escape 된 글자로만 실린다.</li>
 *   <li>자리별 상한 안이어도 전체가 Universe 설정의 한 칸(4000바이트)을 넘으면 저장되지 않는다 — 한글 font-family 는 문자 수의 세 배 바이트다.</li>
 * </ul>
 */
class NotificationMailStyleTest {

    private static final Long UNIVERSE = 7L;
    private static final String CALLER = "operator-1";
    private static final String DEFAULT_CELL = "border:1px solid #d0d7de;padding:4px 8px;white-space:pre-line";

    private final Map<String, String> rows = new HashMap<>();
    private final List<NotificationMessage> outbox = new ArrayList<>();
    private NotificationSettingsStore settingsStore;
    private NotificationMailStyleStore mailStyleStore;
    private String storedStyle;
    private NotificationSettingsService service;
    private NotificationGate gate;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> rows.get(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2))));
        doAnswer(inv -> rows.put(key(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        NamedLock lock = new NamedLock(mock(SchedulerLockRepository.class), mock(LeaseService.class), mock(PlatformTransactionManager.class)) {
            @Override
            public <T> T inLock(String lockName, Supplier<T> work) {
                return work.get();
            }
        };
        SecretCipher cipher = new SecretCipher(Base64.getEncoder().encodeToString(new byte[32]), false);
        NotificationMailSettings mailSettings = new NotificationMailSettings(UniverseConfigRows.inMemory(new HashMap<>()), cipher,
                true, "localhost", 25, "", "", false, "q@example.com");
        MailNotificationChannel mail = new MailNotificationChannel(mailSettings, null, null) {
            @Override
            public void send(NotificationMessage message) {
                outbox.add(message);
            }
        };
        NotificationSender sender = new NotificationSender(List.of(mail));
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(UNIVERSE);
        settingsStore = new NotificationSettingsStore(textStore, lock, "", 50, 0, 0);
        UniverseConfigService universeConfig = mock(UniverseConfigService.class);
        when(universeConfig.rangeValue(any(), any())).thenAnswer(inv -> storedStyle);
        doAnswer(inv -> {
            storedStyle = inv.getArgument(1);
            return null;
        }).when(universeConfig).writeNotificationMailStyle(any(), any());
        mailStyleStore = new NotificationMailStyleStore(universeConfig);
        NotificationLedger ledger = InMemoryNotificationLedger.create(textStore, lock);
        NotificationConditionRunner runner = mock(NotificationConditionRunner.class);
        McpServerVersionService mcp = mock(McpServerVersionService.class);
        when(mcp.catalog()).thenReturn(new McpServerVersionService.Catalog(false, List.of()));
        service = new NotificationSettingsService(settings, settingsStore, ledger, runner, sender, mailSettings, mcp,
                mock(DbSourceService.class), mock(UniverseSourceRepository.class), mailStyleStore);
        gate = new NotificationGate(settings, settingsStore, ledger, runner, sender, mailStyleStore);
        service.saveRecipient(CALLER, null, new NotificationRecipientRequest("ops", null, "mail",
                List.of("user1@example.com"), null));
    }

    private static String key(Object entity, Object id, Object field) {
        return entity + "/" + id + "/" + field;
    }

    /** 문을 지나 메일 통로가 실제로 만든 HTML. */
    private String sentMail(String column, Object value) {
        outbox.clear();
        NotificationOutcome outcome = gate.send(UNIVERSE, CALLER, "ops", new NotificationContent("SendNotification",
                "점검", "글", new NotificationContent.Evidence("SELECT 1", List.of(column, "금액"), List.of(false, true),
                List.<Object[]>of(new Object[]{value, 1200L}), 1, "answer wf-1 #0")));
        assertThat(outcome.status()).isEqualTo(Status.SENT);
        return MailNotificationChannel.html(outbox.get(0), null, null);
    }

    @Test
    void aDeclarationOutsideTheAllowlistIsRefusedOnSaveAndNothingIsStored() {
        assertThatThrownBy(() -> service.saveMailStyle(CALLER, new NotificationMailStyleRequest(
                "font-size:15px", null, "color:#333333; background-image:url(https://x.example/a.png)", null, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("background-image:url(https://x.example/a.png)");
        assertThatThrownBy(() -> service.saveMailStyle(CALLER, new NotificationMailStyleRequest(
                null, "position:absolute", null, null, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("position:absolute");
        assertThatThrownBy(() -> service.saveMailStyle(CALLER, new NotificationMailStyleRequest(
                null, null, "color:red\" onload=\"x", null, null)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.saveMailStyle(CALLER, new NotificationMailStyleRequest(
                null, null, null, "color:#111111;".repeat(40), null)))
                .isInstanceOf(BusinessException.class);

        assertThat(mailStyleStore.load(UNIVERSE)).isNull();
        assertThat(sentMail("품목", "A")).doesNotContain("15px", "url(", "position");
    }

    @Test
    void aStoredDeclarationOutsideTheAllowlistNeverReachesTheMail() {
        service.saveMailStyle(CALLER, new NotificationMailStyleRequest("font-size:15px", null, null, null, null));
        storedStyle = "{\"table\":\"font-size:15px\",\"cell\":\"color:red;background-image:url(https://x.example/a.png)\"}";

        String html = sentMail("품목", "A");

        assertThat(html).contains("<table style=\"border-collapse:collapse;font-size:13px;margin:0 0 16px;font-size:15px\">",
                        "<td style=\"" + DEFAULT_CELL + "\">A</td>")
                .doesNotContain("url(", "color:red");
    }

    @Test
    void aSavedStyleIsInlineOnTableHeaderAndCellsAndABlankSlotFallsBackToTheDefault() {
        String before = sentMail("품목", "A");

        service.saveMailStyle(CALLER, new NotificationMailStyleRequest("font-size:15px", "background-color:#eeeeee",
                "padding:6px 10px; text-align:center", "  ", "color:#0b5394"));
        String html = sentMail("품목", "A");

        String cell = DEFAULT_CELL + ";padding:6px 10px;text-align:center";
        assertThat(html).contains(
                "<table style=\"border-collapse:collapse;font-size:13px;margin:0 0 16px;font-size:15px\">",
                "<th style=\"" + cell + ";background:#f6f8fa;text-align:left;background-color:#eeeeee\">품목</th>",
                "<td style=\"" + cell + "\">A</td>",
                "<td style=\"" + cell + ";text-align:right\">1200</td>",
                "<div style=\"margin:0 0 16px;white-space:pre-wrap\">글</div>");

        service.saveMailStyle(CALLER, new NotificationMailStyleRequest(null, "", " ", null, null));
        assertThat(mailStyleStore.load(UNIVERSE)).isNull();
        assertThat(sentMail("품목", "A")).isEqualTo(before);
    }

    @Test
    void aStyleWhoseWholeSizeExceedsTheColumnIsRefusedAndNothingIsStored() {
        String hangulFonts = ("font-family:" + "가".repeat(100) + ";").repeat(4);
        assertThat(hangulFonts.length()).isLessThanOrEqualTo(500);

        assertThatThrownBy(() -> service.saveMailStyle(CALLER, new NotificationMailStyleRequest(
                hangulFonts, hangulFonts, hangulFonts, hangulFonts, hangulFonts)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("4000");

        assertThat(mailStyleStore.load(UNIVERSE)).isNull();
    }

    @Test
    void valuesStayEscapedWithACustomStyle() {
        service.saveMailStyle(CALLER, new NotificationMailStyleRequest(null, "font-weight:normal",
                "font-family:'Noto Sans KR', sans-serif", null, null));

        String html = sentMail("<b>품목</b>", "<script>x</script>");

        assertThat(html).contains("font-family:&#39;Noto Sans KR&#39;, sans-serif", "&lt;b&gt;품목&lt;/b&gt;</th>",
                        "&lt;script&gt;x&lt;/script&gt;</td>")
                .doesNotContain("<script", "<b>");
    }
}
