package com.daquv.quvi.agent.tool.settings;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.EditSettingAreasHandler;
import com.daquv.quvi.agent.tool.ReadSettingAreasHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.notification.NotificationConditionCheck;
import com.daquv.quvi.dto.notification.NotificationConditionRequest;
import com.daquv.quvi.dto.notification.NotificationIssueAlertRequest;
import com.daquv.quvi.dto.notification.NotificationMailRequest;
import com.daquv.quvi.dto.notification.NotificationMailStyleRequest;
import com.daquv.quvi.dto.notification.NotificationMailTestRequest;
import com.daquv.quvi.dto.notification.NotificationMailTestResult;
import com.daquv.quvi.dto.notification.NotificationMailView;
import com.daquv.quvi.dto.notification.NotificationRecipientRequest;
import com.daquv.quvi.dto.notification.NotificationSettingsView;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.QuFeedThreadService;
import com.daquv.quvi.service.notification.NotificationMailStyle;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the agent changes the Notifications screen's recipients, SQL conditions, mail style and mail
 * channel only through a card a person presses, through the same service calls and role rules as that screen: the
 * agent's call writes nothing; a condition change is a request that its requester cannot approve; the SMTP password is
 * typed on the card by a System Admin and never appears in the conversation; the trial mail is a card a System Admin
 * presses, sent through the screen's trial send with the stored password unless one is typed on the card; a condition
 * test runs the stored SQL as the caller and shows only whether it is met and the row count; and the allowed mail
 * domains and a recipient's file switch are areas of their own, not fields of the mail channel or of the recipient.
 */
class NotificationSettingAreasTest {

    private static final String USER = "user1";
    private static final String OTHER = "user2";
    private static final String RID = "r-1";
    private static final String CID = "c-1";
    private static final Instant REQUESTED_AT = Instant.parse("2026-11-01T00:00:00Z");

    private final SettingService settings = mock(SettingService.class);
    private final NotificationSettingsService service = mock(NotificationSettingsService.class);
    private final QuFeedThreadService quFeed = mock(QuFeedThreadService.class);
    private final SettingAreas areas = new SettingAreas(List.of(
            new NotificationRecipientsSettingArea(service, quFeed),
            new NotificationConditionsSettingArea(service),
            new NotificationMailStyleSettingArea(service),
            new NotificationMailSettingArea(service)));
    private AgentState state;
    private NotificationSettings.Recipient recipient;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        recipient = new NotificationSettings.Recipient();
        recipient.setId(RID);
        recipient.setName("ops");
        recipient.setChannel("mail");
        recipient.setAddresses(new ArrayList<>(List.of("a@acme.example")));
        recipient.setFiles(true);
        when(service.view(USER)).thenAnswer(inv -> view());
        when(service.saveRecipient(eq(USER), any(), any())).thenAnswer(inv -> view());
        when(service.requestCondition(eq(USER), any(), any(), any())).thenAnswer(inv -> view());
        when(service.approve(eq(USER), any(), any(), any())).thenAnswer(inv -> view());
        when(service.saveMail(eq(USER), any())).thenAnswer(inv -> view());
        when(service.saveMailStyle(eq(USER), any())).thenAnswer(inv -> view());
        when(service.saveIssueAlert(eq(USER), any(), any())).thenAnswer(inv -> view());
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallRaisesACardWithEveryAddressAndWritesNothingEvenWithConfirm() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode data = edit("notificationRecipients", "update", RID,
                Map.of("addresses", List.of("a@acme.example", "b@acme.example", "c@acme.example")), true).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("card").path("tool").asText()).isEqualTo("EditQuFeed");
        JsonNode change = data.path("changes").get(0);
        assertThat(change.path("target").asText()).isEqualTo("addresses");
        assertThat(change.path("to").asText()).isEqualTo("a@acme.example, b@acme.example, c@acme.example");
        verify(service, never()).saveRecipient(anyString(), any(), any());
    }

    @Test
    void thePressSavesTheRecipientAsTheScreenDoesKeepingItsFileSwitchAndEndsTheOldNamesIssues() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode res = edit("notificationRecipients", "update", RID,
                Map.of("name", "ops-team", "issueAlertKinds", List.of("voc")), true);

        assertThat(res.path("data").path("message").asText()).startsWith("Applied");
        ArgumentCaptor<NotificationRecipientRequest> saved = ArgumentCaptor.forClass(NotificationRecipientRequest.class);
        verify(service).saveRecipient(eq(USER), eq(RID), saved.capture());
        assertThat(saved.getValue().name()).isEqualTo("ops-team");
        assertThat(saved.getValue().addresses()).containsExactly("a@acme.example");
        assertThat(saved.getValue().files()).isTrue();
        verify(quFeed).endNotificationThreads(1L, USER, "ops", null);
        verify(service).saveIssueAlert(USER, RID, new NotificationIssueAlertRequest(List.of("VOC")));
    }

    @Test
    void theServersAllowedDomainCheckStillRefusesOnThePress() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);
        when(service.saveRecipient(eq(USER), eq(RID), any())).thenThrow(new BusinessException(
                ExceptionMessage.INVALID_INPUT, "addresses outside the allowed mail domains: other.example"));

        JsonNode res = edit("notificationRecipients", "update", RID, Map.of("bccAddresses", List.of("x@other.example")),
                true);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("outside the allowed mail domains");
    }

    @Test
    void theFileSwitchAndTheAllowedDomainsAreNotFieldsOfTheRecipientOrTheMailChannel() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode files = edit("notificationRecipients", "update", RID, Map.of("files", true), true);
        JsonNode domains = edit("notificationMail", "set", null, Map.of("allowedDomains", List.of()), true);

        assertThat(files.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(domains.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(service, never()).saveRecipient(anyString(), any(), any());
        verify(service, never()).saveMail(anyString(), any());
    }

    @Test
    void aSavedMailChannelKeepsItsAllowedDomainsOnASave() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);
        state.setConfirmCardApply(true);

        edit("notificationMail", "set", null, Map.of("enabled", true), true);

        ArgumentCaptor<NotificationMailRequest> saved = ArgumentCaptor.forClass(NotificationMailRequest.class);
        verify(service).saveMail(eq(USER), saved.capture());
        assertThat(saved.getValue().allowedDomains()).isNull();
        assertThat(saved.getValue().host()).isEqualTo("smtp.acme.example");
        assertThat(saved.getValue().password()).isEmpty();
    }

    @Test
    void onlyTheScreensRolesReachTheAreas() throws Exception {
        authenticateAs(QuviRole.SL_EDITOR);
        JsonNode read = get("notificationRecipients");
        JsonNode write = edit("notificationRecipients", "delete", RID, Map.of(), false);

        assertThat(read.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(write.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");

        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);
        JsonNode mailRead = get("notificationMail");
        JsonNode mailWrite = edit("notificationMail", "set", null, Map.of("host", "smtp2.acme.example"), true);

        assertThat(mailRead.path("data").path("body").path("editable").asBoolean()).isFalse();
        assertThat(mailWrite.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).saveMail(anyString(), any());
    }

    @Test
    void theSmtpPasswordIsTypedOnTheCardAndNeverReadBackOrPassedAsText() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode plain = edit("notificationMail", "set", null, Map.of("password", "hunter2"), false);
        assertThat(plain.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");

        JsonNode card = edit("notificationMail", "set", null,
                Map.of("host", "smtp2.acme.example", "password", Map.of("secret", true)), false).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.path("secretFields").get(0).asText()).isEqualTo("password");

        JsonNode moved = edit("notificationMail", "set", null, Map.of("host", "smtp2.acme.example"), false);
        assertThat(moved.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");

        state.setConfirmCardApply(true);
        state.setCardSecrets(Map.of("password", "s3cret-typed-value"));
        String res = editRaw("notificationMail", "set", null,
                Map.of("host", "smtp2.acme.example", "password", Map.of("secret", true)), true);

        ArgumentCaptor<NotificationMailRequest> saved = ArgumentCaptor.forClass(NotificationMailRequest.class);
        verify(service).saveMail(eq(USER), saved.capture());
        assertThat(saved.getValue().password()).isEqualTo("s3cret-typed-value");
        assertThat(saved.getValue().host()).isEqualTo("smtp2.acme.example");
        assertThat(res).doesNotContain("s3cret-typed-value");
        JsonNode value = get("notificationMail").path("data").path("body").path("value");
        assertThat(value.has("password")).isFalse();
        assertThat(value.path("passwordFrom").asText()).isEqualTo("screen");
    }

    @Test
    void aConditionChangeIsARequestAndItsRequesterCannotApproveIt() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        state.setConfirmCardApply(true);

        JsonNode add = edit("notificationConditions", "add", null,
                Map.of("recipientId", RID, "name", "late lots", "sql", "SELECT 1 FROM lots WHERE late = 1"), true);
        assertThat(add.path("data").path("message").asText()).startsWith("Applied");
        verify(service).requestCondition(USER, RID, null,
                new NotificationConditionRequest("late lots", "SELECT 1 FROM lots WHERE late = 1", null));

        pending(USER);
        JsonNode own = edit("notificationConditions", "approve", CID, Map.of("requestedAt", REQUESTED_AT.toString()),
                true);
        assertThat(own.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(service, never()).approve(anyString(), any(), any(), any());
    }

    @Test
    void anotherAdminsApprovalBindsToTheRequestTheyRead() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        pending(OTHER);

        JsonNode unbound = edit("notificationConditions", "approve", CID, Map.of(), false);
        assertThat(unbound.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        JsonNode stale = edit("notificationConditions", "approve", CID,
                Map.of("requestedAt", "2026-10-01T00:00:00Z"), false);
        assertThat(stale.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        JsonNode card = edit("notificationConditions", "approve", CID, Map.of("requestedAt", REQUESTED_AT.toString()),
                false).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.path("changes").toString()).contains("SELECT 1 FROM lots");
        verify(service, never()).approve(anyString(), any(), any(), any());

        state.setConfirmCardApply(true);
        edit("notificationConditions", "approve", CID, Map.of("requestedAt", REQUESTED_AT.toString()), true);
        verify(service).approve(USER, RID, CID, REQUESTED_AT);
    }

    @Test
    void theMailStylePressKeepsTheSlotsItDoesNotName() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);

        JsonNode card = edit("notificationMailStyle", "set", null, Map.of("cell", "padding:4px"), false).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        verify(service, never()).saveMailStyle(anyString(), any());

        state.setConfirmCardApply(true);
        edit("notificationMailStyle", "set", null, Map.of("cell", "padding:4px"), true);
        verify(service).saveMailStyle(USER, new NotificationMailStyleRequest("border:1px solid #ccc", null,
                "padding:4px", null, null));
    }

    @Test
    void aConditionEvalRunsTheStoredSqlAsTheCallerAndShowsOnlyWhetherItIsMetAndTheRowCount() {
        pending(OTHER);
        SettingArea conditions = areas.find("notificationConditions").orElseThrow();
        SettingScope scope = new SettingScope(USER, 1L, 7L);
        when(service.testCondition(USER, RID, CID, true)).thenReturn(new NotificationConditionCheck(true, 3, false, null));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) conditions.test(scope, "condition", CID,
                Map.of("pending", true));

        verify(service).testCondition(USER, RID, CID, true);
        assertThat(result).containsEntry("met", true).containsEntry("rows", 3L).containsEntry("ran", true);
        assertThat(result.keySet()).containsOnly("condition", "tested", "ran", "met", "rows");
        assertThat(conditions.testers()).isEqualTo(SettingArea.ADMINS);

        // 승인된 정의가 없는 조건의 쓰이는 SQL 은 시험할 것이 없다 — 화면처럼 돌리기 전에 거절한다.
        assertThatThrownBy(() -> conditions.test(scope, "condition", CID, Map.of()))
                .isInstanceOf(SettingRefusal.class);
        verify(service, never()).testCondition(USER, RID, CID, false);
    }

    @Test
    void aConditionTestWhoseSourceCutTheRowsSaysTheRowCountIsALowerBound() {
        pending(OTHER);
        SettingArea conditions = areas.find("notificationConditions").orElseThrow();
        when(service.testCondition(USER, RID, CID, true)).thenReturn(new NotificationConditionCheck(true, 1000, true, null));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) conditions.test(new SettingScope(USER, 1L, 7L),
                "condition", CID, Map.of("pending", true));

        assertThat(result).containsEntry("rows", 1000L).containsEntry("hasMore", true);
    }

    @Test
    void aConditionThatCannotRunIsAFailureResultNotAMetOrUnmetOne() {
        pending(OTHER);
        SettingArea conditions = areas.find("notificationConditions").orElseThrow();
        when(service.testCondition(USER, RID, CID, true))
                .thenReturn(new NotificationConditionCheck(false, 0, false, "table lots does not exist"));

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) conditions.test(new SettingScope(USER, 1L, 7L),
                "condition", CID, Map.of("pending", true));

        assertThat(result).containsEntry("ran", false).containsEntry("failure", "table lots does not exist")
                .doesNotContainKeys("met", "rows");
    }

    @Test
    void theTrialMailIsACardThatSendsOnlyOnASystemAdminsPress() throws Exception {
        authenticateAs(QuviRole.UNIVERSE_ADMIN);
        JsonNode ua = edit("notificationMail", "send", null, Map.of("to", "me@acme.example"), false);
        assertThat(ua.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");

        authenticateAs(QuviRole.SYSTEM_ADMIN);
        JsonNode noAddress = edit("notificationMail", "send", null, Map.of(), false);
        assertThat(noAddress.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        JsonNode card = edit("notificationMail", "send", null, Map.of("to", "me@acme.example"), true).path("data");
        assertThat(card.path("confirmRequired").asBoolean()).isTrue();
        assertThat(card.path("message").asText()).contains("Sends one real email to me@acme.example");
        verify(service, never()).testMail(any());

        when(service.testMail(any())).thenReturn(new NotificationMailTestResult(true, null));
        state.setConfirmCardApply(true);
        JsonNode sent = edit("notificationMail", "send", null, Map.of("to", "me@acme.example"), true);

        ArgumentCaptor<NotificationMailTestRequest> trial = ArgumentCaptor.forClass(NotificationMailTestRequest.class);
        verify(service).testMail(trial.capture());
        assertThat(trial.getValue().to()).isEqualTo("me@acme.example");
        assertThat(trial.getValue().host()).isEqualTo("smtp.acme.example");
        // 비운 비밀번호 — service 가 지금 쓰는 비밀번호를 쓴다(화면의 빈 칸과 같다).
        assertThat(trial.getValue().password()).isEmpty();
        assertThat(sent.path("data").path("result").path("sent").asBoolean()).isTrue();
        verify(service, never()).saveMail(anyString(), any());
    }

    @Test
    void aTrialOverAnotherRelayNeedsThePasswordTypedOnTheCardAndNeverShowsIt() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode moved = edit("notificationMail", "send", null, Map.of("to", "me@acme.example",
                "host", "smtp2.acme.example"), false);
        assertThat(moved.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");

        when(service.testMail(any())).thenReturn(new NotificationMailTestResult(false, "535 auth failed"));
        state.setConfirmCardApply(true);
        state.setCardSecrets(Map.of("password", "s3cret-typed-value"));
        String res = editRaw("notificationMail", "send", null, Map.of("to", "me@acme.example",
                "host", "smtp2.acme.example", "password", Map.of("secret", true)), true);

        ArgumentCaptor<NotificationMailTestRequest> trial = ArgumentCaptor.forClass(NotificationMailTestRequest.class);
        verify(service).testMail(trial.capture());
        assertThat(trial.getValue().password()).isEqualTo("s3cret-typed-value");
        assertThat(trial.getValue().host()).isEqualTo("smtp2.acme.example");
        assertThat(res).doesNotContain("s3cret-typed-value").contains("535 auth failed");
        verify(service, never()).saveMail(anyString(), any());
    }

    @Test
    void theTrialAddressIsOnlyForSend() throws Exception {
        authenticateAs(QuviRole.SYSTEM_ADMIN);

        JsonNode res = edit("notificationMail", "set", null, Map.of("to", "me@acme.example"), false);

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    private void pending(String requester) {
        NotificationSettings.Condition c = new NotificationSettings.Condition();
        c.setId(CID);
        NotificationSettings.Pending p = new NotificationSettings.Pending();
        p.setChange(NotificationSettings.Change.CREATE);
        p.setName("late lots");
        p.setSql("SELECT 1 FROM lots WHERE late = 1");
        p.setUniverseSourceId(11L);
        p.setRequestedBy(requester);
        p.setRequestedAt(REQUESTED_AT);
        c.setPending(p);
        recipient.setConditions(new ArrayList<>(List.of(c)));
    }

    private NotificationSettingsView view() {
        NotificationMailView mail = new NotificationMailView("screen", false, "smtp.acme.example", 587, "mailer",
                "screen", true, "noreply@acme.example", OTHER, REQUESTED_AT, false, List.of("acme.example"), false);
        NotificationMailStyle style = new NotificationMailStyle("border:1px solid #ccc", null, null, null, null);
        return new NotificationSettingsView(1L, true, 60, 100, 50, null, null, mail, List.of(recipient), List.of(),
                List.of(new NotificationSettingsView.SourceOption(11L, "warehouse", true, true)), USER, Map.of(), style,
                new NotificationMailStyle(), List.of("padding", "border"));
    }

    private JsonNode get(String area) throws Exception {
        ReadSettingAreasHandler handler = new ReadSettingAreasHandler(SettingBundle.QU_FEED,
                settings, areas);
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.READ_QU_FEED.wire(), handler.execute(state, ToolName.READ_QU_FEED.wire(), args)));
    }

    private JsonNode edit(String area, String op, String id, Map<String, Object> values, boolean confirm)
            throws Exception {
        return JsonMappers.DEFAULT.readTree(editRaw(area, op, id, values, confirm));
    }

    private String editRaw(String area, String op, String id, Map<String, Object> values, boolean confirm)
            throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("area", area);
        args.put("op", op);
        if (id != null) {
            args.put("id", id);
        }
        args.put("values", values);
        args.put("confirm", confirm);
        return new EditSettingAreasHandler(SettingBundle.QU_FEED,
                settings, areas).execute(state, ToolName.EDIT_QU_FEED.wire(), args);
    }

    private static void authenticateAs(QuviRole role) {
        User user = User.builder().userId(USER).userPwd("x").userNm(USER).build();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.of(role));
        SecurityContext ctx = new SecurityContextImpl();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(ctx);
    }
}
