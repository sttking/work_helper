package com.daquv.quviagent.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quviagent.contract.Contracts.Fixture;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** boundary — the agent's own types read every fixture the web side also reads, and write the same JSON back. */
class ContractRoundTripTest {

    private static final Map<String, Class<?>> TYPES = Map.ofEntries(
            Map.entry("common.error", ErrorEnvelope.class),
            Map.entry("identity.claims", Claims.class),
            Map.entry("web-agent.answer-request", SessionApi.AnswerRequest.class),
            Map.entry("web-agent.ask-open-request", SessionApi.AskOpenRequest.class),
            Map.entry("web-agent.ask-opened", SessionApi.AskOpened.class),
            Map.entry("web-agent.ask-decision-request", SessionApi.AskDecisionRequest.class),
            Map.entry("web-agent.capabilities", ServerCapabilities.class),
            Map.entry("web-agent.session", SessionApi.Session.class),
            Map.entry("web-agent.session-create-request", SessionApi.SessionCreateRequest.class),
            Map.entry("web-agent.session-list", SessionApi.SessionList.class),
            Map.entry("web-agent.session-summary", SessionApi.SessionSummary.class),
            Map.entry("web-agent.sub-session-list", SessionApi.SubSessionList.class),
            Map.entry("web-agent.session-list-event", Events.SessionListEvent.class),
            Map.entry("web-agent.read-request", SessionApi.ReadRequest.class),
            Map.entry("web-agent.read-mark", SessionApi.ReadMark.class),
            Map.entry("web-agent.pin-state", SessionApi.PinState.class),
            Map.entry("web-agent.decision-request", SessionApi.DecisionRequest.class),
            Map.entry("web-agent.empty-request", SessionApi.EmptyRequest.class),
            Map.entry("web-agent.entry-page", SessionApi.EntryPage.class),
            Map.entry("web-agent.message-request", SessionApi.MessageRequest.class),
            Map.entry("web-agent.member", SessionApi.Member.class),
            Map.entry("web-agent.member-add-request", SessionApi.MemberAddRequest.class),
            Map.entry("web-agent.message-response", SessionApi.MessageResponse.class),
            Map.entry("web-agent.share-request", SessionApi.EmptyRequest.class),
            Map.entry("web-agent.share-response", SessionApi.ShareResponse.class),
            Map.entry("web-agent.withdraw-request", SessionApi.WithdrawRequest.class),
            Map.entry("web-agent.withdraw-response", SessionApi.WithdrawResponse.class),
            Map.entry("web-agent.background-work", SessionApi.BackgroundWork.class),
            Map.entry("web-agent.stop-background-request", SessionApi.StopBackgroundRequest.class),
            Map.entry("web-agent.stop-background-response", SessionApi.StopBackgroundResponse.class),
            Map.entry("web-agent.send-now-response", SessionApi.SendNowResponse.class),
            Map.entry("web-agent.retract-request", SessionApi.EmptyRequest.class),
            Map.entry("web-agent.retract-response", SessionApi.RetractResponse.class),
            Map.entry("web-agent.table-page", SessionApi.TablePage.class),
            Map.entry("web-agent.data-lookup", SessionApi.DataLookup.class),
            Map.entry("web-agent.ui-resource", SessionApi.UiResource.class),
            Map.entry("web-agent.tool-screen", SessionApi.ToolScreen.class),
            Map.entry("web-agent.tool-screen-failure", SessionApi.ToolScreenFailure.class),
            Map.entry("web-agent.screen-request", SessionApi.ScreenRequest.class),
            Map.entry("web-agent.screen-result", SessionApi.ScreenResult.class),
            Map.entry("web-agent.screen-answer-request", SessionApi.ScreenAnswerRequest.class),
            Map.entry("web-agent.sql-run-request", SessionApi.SqlRunRequest.class),
            Map.entry("web-agent.sql-page", SessionApi.SqlPage.class),
            Map.entry("web-agent.file-list", SessionApi.FileList.class),
            Map.entry("web-agent.canvas-frame", SessionApi.CanvasFrame.class),
            Map.entry("web-agent.canvas-tool-call", SessionApi.CanvasToolCall.class),
            Map.entry("web-agent.canvas-app-input", SessionApi.CanvasAppInput.class),
            Map.entry("web-agent.canvas-app", SessionApi.CanvasApp.class),
            Map.entry("web-agent.dictation-response", SessionApi.DictationResponse.class),
            Map.entry("web-agent.user-settings", SettingsApi.UserSettings.class),
            Map.entry("web-agent.user-settings-response", SettingsApi.UserSettingsResponse.class),
            Map.entry("web-agent.app-summary", AppsApi.AppSummary.class),
            Map.entry("web-agent.app-list", AppsApi.AppList.class),
            Map.entry("web-agent.app-input", AppsApi.AppInput.class),
            Map.entry("web-agent.app-share-request", AppsApi.AppShareRequest.class),
            Map.entry("web-agent.app-share", AppsApi.AppShare.class),
            Map.entry("web-agent.app-tool-call-request", AppsApi.AppToolCallRequest.class),
            Map.entry("web-agent.app-tool-call-result", AppsApi.AppToolCallResult.class),
            Map.entry("web-agent.app-file-save-request", AppsApi.AppFileSaveRequest.class),
            Map.entry("web-agent.page-file-formats", AppsApi.PageFileFormats.class),
            Map.entry("web-agent.page-file-call", AppsApi.PageFileCall.class),
            Map.entry("web-agent.app-bundle", AppsApi.AppBundle.class),
            Map.entry("web-agent.market", MarketApi.Overview.class),
            Map.entry("web-agent.market-app-put-up", MarketApi.AppPutUp.class),
            Map.entry("web-agent.market-skill-put-up", MarketApi.SkillPutUp.class),
            Map.entry("web-agent.market-pick", MarketApi.PickInput.class),
            Map.entry("web-agent.market-content", MarketApi.ContentInput.class),
            Map.entry("web-agent.market-proposal-list", MarketApi.ProposalList.class),
            Map.entry("web-agent.starter-question-list", StarterQuestionsApi.StarterQuestionList.class),
            Map.entry("web-agent.secret-card-view", SecretCardApi.SecretCardView.class),
            Map.entry("web-agent.secret-card-apply-request", SecretCardApi.SecretCardApplyRequest.class),
            Map.entry("web-agent.secret-card-applied", SecretCardApi.SecretCardApplied.class),
            Map.entry("web-agent.secret-card-cancel-request", SecretCardApi.SecretCardCancelRequest.class),
            Map.entry("web-agent.session-model-request", SessionApi.SessionModelRequest.class),
            Map.entry("web-agent.session-orchestrator-request", SessionApi.SessionOrchestratorRequest.class),
            Map.entry("web-agent.session-rename-request", SessionApi.SessionRenameRequest.class),
            Map.entry("web-agent.event-workflow-started", Events.WorkflowStarted.class),
            Map.entry("web-agent.event-workflow-completed", Events.WorkflowCompleted.class),
            Map.entry("web-agent.event-message-started", Events.MessageStarted.class),
            Map.entry("web-agent.event-message-completed", Events.MessageCompleted.class),
            Map.entry("web-agent.event-message-delta", Events.MessageDelta.class),
            Map.entry("web-agent.event-node-started", Events.NodeStarted.class),
            Map.entry("web-agent.event-node-completed", Events.NodeCompleted.class),
            Map.entry("web-agent.event-session-updated", Events.SessionUpdated.class),
            Map.entry("web-agent.event-history-earlier", Events.HistoryEarlier.class),
            Map.entry("web-agent.history-page", SessionApi.EventPage.class),
            Map.entry("web-agent.event-usage", Events.Usage.class),
            Map.entry("web-agent.event-ping", Events.Ping.class),
            Map.entry("web-agent.event-tool-progress", Events.ToolProgress.class),
            Map.entry("web-agent.event-messages-retracted", Events.MessagesRetracted.class),
            Map.entry("web-agent.event-words-waiting", Events.WordsWaiting.class),
            Map.entry("web-agent.entry-user-message", Entries.UserMessage.class),
            Map.entry("web-agent.entry-agent-message", Entries.AgentMessage.class),
            Map.entry("web-agent.entry-tool-call", Entries.ToolCall.class),
            Map.entry("web-agent.entry-question", Entries.Question.class),
            Map.entry("web-agent.entry-confirmation", Entries.Confirmation.class),
            Map.entry("web-agent.card-picture", SessionApi.CardPicture.class),
            Map.entry("web-agent.entry-task", Entries.Task.class),
            Map.entry("web-agent.entry-compaction", Entries.Compaction.class),
            Map.entry("web-agent.entry-data-response", Entries.DataResponse.class),
            Map.entry("web-agent.entry-file", Entries.File.class),
            Map.entry("web-agent.entry-plan", Entries.Plan.class),
            Map.entry("web-agent.entry-canvas", Entries.Canvas.class),
            Map.entry("web-agent.entry-canvas-look", Entries.CanvasLook.class),
            Map.entry("web-agent.entry-follow-ups", Entries.FollowUps.class),
            Map.entry("web-agent.entry-notice", Entries.Notice.class),
            Map.entry("web-agent.entry-voice-talk", Entries.VoiceTalk.class),
            Map.entry("web-agent.voice-talk-request", SessionApi.VoiceTalkRequest.class),
            Map.entry("web-agent.room-list", RoomsApi.RoomList.class),
            Map.entry("web-agent.room-detail", RoomsApi.RoomDetail.class),
            Map.entry("web-agent.room-message-page", RoomsApi.MessagePage.class),
            Map.entry("web-agent.room-say-request", RoomsApi.SayRequest.class),
            Map.entry("web-agent.room-notice-list", RoomsApi.NoticeRoomList.class),
            Map.entry("web-agent.auth-options", AuthApi.AuthOptions.class),
            Map.entry("web-agent.login-request", AuthApi.LoginRequest.class),
            Map.entry("web-agent.login-step", AuthApi.LoginStepResponse.class),
            Map.entry("web-agent.code-request", AuthApi.CodeRequest.class),
            Map.entry("web-agent.enrollment-start", AuthApi.EnrollmentStart.class),
            Map.entry("web-agent.password-request", AuthApi.PasswordRequest.class),
            Map.entry("web-agent.signup-request", AuthApi.SignupRequest.class),
            Map.entry("web-agent.access-token", AuthApi.AccessToken.class),
            Map.entry("web-agent.session-extended", AuthApi.SessionExtended.class),
            Map.entry("web-agent.consent-request", AuthApi.ConsentRequest.class),
            Map.entry("web-agent.consent-decision", AuthApi.ConsentDecision.class),
            Map.entry("web-agent.consent-location", AuthApi.ConsentLocation.class),
            Map.entry("web-agent.my-account", AccountApi.MyAccount.class),
            Map.entry("web-agent.name-request", AccountApi.NameRequest.class),
            Map.entry("web-agent.password-change-request", AccountApi.PasswordChangeRequest.class),
            Map.entry("web-agent.current-code-request", AccountApi.CurrentCodeRequest.class),
            Map.entry("web-agent.recovery-codes", AccountApi.RecoveryCodes.class),
            Map.entry("web-agent.connected-client-list", AccountApi.ConnectedClientList.class),
            Map.entry("web-agent.signing-key-rotated", AccountApi.SigningKeyRotated.class),
            Map.entry("web-agent.audit-page", AuditApi.AuditPage.class),
            Map.entry("web-agent.audit-counts", AuditApi.AuditCounts.class),
            Map.entry("web-agent.permission-list", AccessApi.PermissionList.class),
            Map.entry("web-agent.custom-role", AccessApi.CustomRole.class),
            Map.entry("web-agent.custom-role-list", AccessApi.CustomRoleList.class),
            Map.entry("web-agent.custom-role-input", AccessApi.CustomRoleInput.class),
            Map.entry("web-agent.holders-request", AccessApi.HoldersRequest.class),
            Map.entry("web-agent.idp-mappings-request", AccessApi.IdpMappingsRequest.class),
            Map.entry("web-agent.card-list", SessionApi.CardList.class),
            Map.entry("web-agent.to-check-list", SessionApi.ToCheckList.class),
            Map.entry("web-agent.call-list", SessionApi.CallList.class),
            Map.entry("web-agent.call-answer", SessionApi.CallAnswer.class),
            Map.entry("web-agent.call-answered", SessionApi.CallAnswered.class),
            Map.entry("web-agent.announcement", AnnouncementsApi.Announcement.class),
            Map.entry("web-agent.update-note-list", AnnouncementsApi.UpdateNoteList.class),
            Map.entry("web-agent.announcement-item", AnnouncementsApi.AnnouncementItem.class),
            Map.entry("web-agent.announcement-row-list", AnnouncementsApi.AnnouncementRowList.class),
            Map.entry("web-agent.announcement-input", AnnouncementsApi.AnnouncementInput.class),
            Map.entry("web-agent.announcement-group", AnnouncementsApi.AnnouncementGroup.class),
            Map.entry("web-agent.announcement-group-list", AnnouncementsApi.AnnouncementGroupList.class),
            Map.entry("web-agent.announcement-group-input", AnnouncementsApi.AnnouncementGroupInput.class),
            Map.entry("web-agent.mcp-server", McpServersApi.McpServer.class),
            Map.entry("web-agent.mcp-server-list", McpServersApi.McpServerList.class),
            Map.entry("web-agent.mcp-connection-list", McpServersApi.PersonalConnectionList.class),
            Map.entry("web-agent.mcp-server-input", McpServersApi.McpServerInput.class),
            Map.entry("web-agent.mcp-server-edit", McpServersApi.McpServerEdit.class),
            Map.entry("web-agent.mcp-server-probe-input", McpServersApi.McpServerProbeInput.class),
            Map.entry("web-agent.mcp-server-probe", McpServersApi.McpServerProbe.class),
            Map.entry("web-agent.me", PeopleApi.Me.class),
            Map.entry("web-agent.account", PeopleApi.Account.class),
            Map.entry("web-agent.account-list", PeopleApi.AccountList.class),
            Map.entry("web-agent.account-input", PeopleApi.AccountInput.class),
            Map.entry("web-agent.account-issued", PeopleApi.AccountIssued.class),
            Map.entry("web-agent.roles-request", PeopleApi.RolesRequest.class),
            Map.entry("web-agent.expiry-request", PeopleApi.ExpiryRequest.class),
            Map.entry("web-agent.ui-probe-request", PeopleApi.UiProbeRequest.class),
            Map.entry("web-agent.password-issued", PeopleApi.PasswordIssued.class),
            Map.entry("web-agent.built-in-role-list", PeopleApi.BuiltInRoleList.class),
            Map.entry("web-agent.role-idp-mapping-list", PeopleApi.RoleIdpMappingList.class),
            Map.entry("web-agent.role-idp-mappings-request", PeopleApi.RoleIdpMappingsRequest.class),
            Map.entry("web-agent.role-idp-preview-request", PeopleApi.RoleIdpPreviewRequest.class),
            Map.entry("web-agent.role-idp-preview", PeopleApi.RoleIdpPreview.class),
            Map.entry("web-agent.signup-code-list", PeopleApi.SignupCodeList.class),
            Map.entry("web-agent.signup-code-input", PeopleApi.SignupCodeInput.class),
            Map.entry("web-agent.signup-code-issued", PeopleApi.SignupCodeIssued.class));

    @Test
    void everyFixtureNamesAKindTheAgentKnows() {
        Set<String> unnamed = new HashSet<>();
        for (Fixture f : Contracts.fixtures()) {
            if (!isUnion(f) && !TYPES.containsKey(f.key())) {
                unnamed.add(f.key());
            }
        }
        assertThat(unnamed).isEmpty();
    }

    @Test
    void agentTypesWriteBackTheSameJsonForEveryFixtureWithoutUnknownProperties() throws Exception {
        List<String> differing = new ArrayList<>();
        for (Fixture f : Contracts.fixtures()) {
            if (f.forwardCompat()) {
                continue;
            }
            JsonNode back = writeBack(read(f));
            if (!back.equals(f.json())) {
                differing.add(f.path().getFileName() + " -> " + back);
            }
        }
        assertThat(differing).isEmpty();
    }

    @Test
    void forwardCompatFixturesReadWithoutErrorAndKeepWhatTheTypeKnows() throws Exception {
        Set<String> seen = new HashSet<>();
        List<String> differing = new ArrayList<>();
        for (Fixture f : Contracts.fixtures()) {
            if (!f.forwardCompat()) {
                continue;
            }
            seen.add(f.key());
            Object value = read(f);
            if (value instanceof JsonNode raw) {
                assertThat(raw).as("unknown type is passed on as it is: " + f.path()).isEqualTo(f.json());
                continue;
            }
            ObjectNode expected = f.json().deepCopy();
            Set<String> known = new HashSet<>();
            for (RecordComponent c : value.getClass().getRecordComponents()) {
                known.add(c.getName());
            }
            expected.retain(known);
            if (!writeBack(value).equals(expected)) {
                differing.add(f.path().getFileName().toString());
            }
        }
        assertThat(differing).isEmpty();
        assertThat(seen).contains("web-agent.event", "web-agent.entry", "web-agent.entry-tool-call",
                "web-agent.entry-page", "web-agent.capabilities", "common.error", "identity.claims");
    }

    @Test
    void aNodeOfAnUnknownTypeInsideAnEventIsKeptWhole() throws Exception {
        JsonNode event = Contracts.fixtures().stream()
                .filter(f -> f.path().getFileName().toString().contains("node-with-unknown-type")).findFirst()
                .orElseThrow().json();
        Events.NodeCompleted read = Contracts.MAPPER.treeToValue(event, Events.NodeCompleted.class);
        assertThat(read.node().path("type").asText()).isEqualTo("diagram");
        assertThat(writeBack(read)).isEqualTo(event);
    }

    private static boolean isUnion(Fixture f) {
        return f.area().equals("web-agent") && (f.name().equals("event") || f.name().equals("entry"));
    }

    private static JsonNode writeBack(Object value) throws Exception {
        return Contracts.MAPPER.readTree(Contracts.MAPPER.writeValueAsString(value));
    }

    private static Object read(Fixture f) throws Exception {
        if (isUnion(f)) {
            return f.name().equals("event") ? Unions.readEvent(f.json()) : Unions.readEntry(f.json());
        }
        return Contracts.MAPPER.treeToValue(f.json(), TYPES.get(f.key()));
    }
}
