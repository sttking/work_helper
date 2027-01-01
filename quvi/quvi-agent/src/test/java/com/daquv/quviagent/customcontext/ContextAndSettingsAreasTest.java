package com.daquv.quviagent.customcontext;

import com.daquv.quviagent.announcement.AnnouncementPermissions;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.areas.AreaFiles;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.context.EditContextTool;
import com.daquv.quviagent.runtime.tool.context.ListContextsTool;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the shared resources' screens (Announcements, a person's own Memory and Skills and their commits, Approval
 * Requests) are written in conversation through the screens' services, by the people the screens let, behind a card the
 * person presses; a person who may not is offered nothing and refused, and a person never approves their own request.
 * An edit or delete of another person's item takes that person's commit first, and a refused one leaves none.
 * The card that approves a request holds every value the approval changes, each from its current value to the requested one.
 *
 * Rule: AGH-I35, ACC-I18, QRG-I4
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPeople.Identity.class)
@ExtendWith(InEnglish.class)
class ContextAndSettingsAreasTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private CustomContextChanges changes;
    @Autowired
    private CustomContexts contexts;
    @Autowired
    private OrchestratorContextEdits edits;
    @Autowired
    private PersonalContextCommits commits;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        CustomContextApiCalls.clean(jdbc);
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('announcement', 'announcementGroup')");
        // root 는 System Admin(승인할 수 있다). wes 는 공유 항목을 쓰기만 하고, ann 은 아무 권한이 없다. pat 은 공지를 쓴다.
        CustomContextApiCalls.person(jdbc, "root", 1L, "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        CustomContextApiCalls.person(jdbc, "ann", 1L);
        CustomContextApiCalls.person(jdbc, "wes", 1L);
        CustomContextApiCalls.person(jdbc, "pat", 1L);
        TestPermissions.grant(jdbc, "wes", CustomContextPermissions.SHARED_CONTEXT_WRITE);
        TestPermissions.grant(jdbc, "pat", AnnouncementPermissions.ANNOUNCEMENT_WRITE);
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    // Memory·Skill 화면은 제 도구(ListContexts·EditContext)에 영역이 얹힌다 — 새 도구가 아니다.
    private ToolHandler tool(String person, String name) {
        ToolGate gate = relay.gate(person, "conv-1", McpClient.none());
        if (EditContextTool.NAME.equals(name)) {
            return areaTools.mountEdit(new EditContextTool(edits, person, gate), SettingBundle.CONTEXT, person, gate, null);
        }
        if (ListContextsTool.NAME.equals(name)) {
            return areaTools.mountRead(new ListContextsTool(edits, person), SettingBundle.CONTEXT, person);
        }
        return areaTools.handlers(person, gate).stream().filter(h -> h.canHandle(name)).findFirst().orElseThrow();
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private CompletableFuture<String> start(String person, Map<String, Object> arguments) {
        String name = List.of("announcements", "voice-key", "voice-waiting").contains(arguments.get("area")) ? "EditSettings" : "EditContext";
        ToolHandler edit = tool(person, name);
        return CompletableFuture.supplyAsync(() -> {
            try {
                return edit.execute(control, "call-1", name, arguments);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private Entry.Confirmation awaitCard(CompletableFuture<String> running) throws Exception {
        for (int i = 0; i < 500; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no card; the call said: " + (running.isDone() ? running.get() : "(running)"));
    }

    private JsonNode json(String text) throws Exception {
        return JsonMappers.DEFAULT.readTree(text);
    }

    private JsonNode pressed(String person, Map<String, Object> arguments, Decision decision) throws Exception {
        events.clear();
        CompletableFuture<String> running = start(person, arguments);
        Entry.Confirmation card = awaitCard(running);
        relay.decide(card.id(), decision, person);
        return json(running.get(10, TimeUnit.SECONDS));
    }

    @Test
    void anAnnouncementIsWrittenByTheHolderOfItsPermissionOnlyAndOnlyAfterThePress() throws Exception {
        assertThat(areaTools.offered("pat")).contains(SettingBundle.SETTINGS);

        CompletableFuture<String> running = start("pat", args("area", "announcements", "op", "add",
                "values", args("message", "Maintenance tonight", "level", "warning")));
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).contains("message", "level");
        assertThat(json(tool("pat", "ReadSettings").execute(control, "c", "ReadSettings",
                args("area", "announcements"))).path("data").path("value")).as("nothing before the press").isEmpty();

        relay.decide(card.id(), Decision.APPROVE, "pat");
        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(json(tool("pat", "ReadSettings").execute(control, "c", "ReadSettings",
                args("area", "announcements"))).path("data").path("value")).hasSize(1);
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'ANNOUNCEMENT_CHANGED'",
                String.class)).containsExactly("create");

        // ann 은 공지를 쓸 권한이 없다 — 설정 도구는 받아도(내 설정이 있다) 공지 영역은 열리지 않고 보이지도 않는다.
        JsonNode refused = json(tool("ann", "EditSettings").execute(control, "c", "EditSettings",
                args("area", "announcements", "op", "add", "values", args("message", "Hello"))));
        assertThat(refused.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(json(tool("ann", "ReadSettings").execute(control, "c", "ReadSettings", args())).path("data")
                .path("areas").toString()).doesNotContain("announcements");
    }

    @Test
    void aPersonMakesTurnsOffAndCommitsTheirOwnMemoryByCardsAndAnotherPersonNeverSeesIt() throws Exception {
        JsonNode made = pressed("ann", args("area", "personal-context", "op", "add", "values",
                args("kind", "MEMORY", "name", "Integers", "body", "integers only")), Decision.APPROVE);
        assertThat(made.path("success").asBoolean()).as(made.toString()).isTrue();
        String id = contexts.personal("ann").get(0).id();
        assertThat(contexts.personal("ann").get(0).on()).isTrue();

        pressed("ann", args("area", "personal-context", "op", "disable", "id", id), Decision.APPROVE);
        assertThat(contexts.personal("ann").get(0).on()).isFalse();

        JsonNode committed = pressed("ann", args("area", "personal-context", "op", "run"), Decision.APPROVE);
        assertThat(committed.path("success").asBoolean()).as(committed.toString()).isTrue();

        String bobsView = tool("wes", "ListContexts").execute(control, "c", "ListContexts",
                args("area", "personal-context"));
        assertThat(bobsView).doesNotContain("Integers");
    }

    // 2026-12-28: 기본 Universe 가 없는 사람 모두에게 이 영역이 "역할에 열려 있지 않다" 며 닫혀 있었다.
    @Test
    void aPersonWithNoRoleAndNoUniverseOpensTheirOwnMemoryAndSkills() throws Exception {
        CustomContextApiCalls.person(jdbc, "new", null);
        JsonNode made = pressed("new", args("area", "personal-context", "op", "add", "values", args("kind", "SKILL",
                "name", "Weekly", "description", "when weekly", "body", "steps")), Decision.APPROVE);
        assertThat(made.path("success").asBoolean()).as(made.toString()).isTrue();

        JsonNode read = json(tool("new", "ListContexts").execute(control, "c", "ListContexts",
                args("area", "personal-context")));
        assertThat(read.path("data").path("value").path("items")).hasSize(1);
        assertThat(contexts.forTurn("new").personSkills()).extracting(TurnCustomContext.Item::name)
                .containsExactly("Weekly");
    }

    @Test
    void aSystemAdminTurnsPersonalItemsOff_andTheRefusalNamesThatAndNotTheRoles() throws Exception {
        pressed("ann", args("area", "personal-context", "op", "add", "values",
                args("kind", "MEMORY", "name", "Integers", "body", "integers only")), Decision.APPROVE);
        JsonNode notTheirs = json(tool("ann", "EditSettings").execute(control, "c", "EditSettings",
                args("area", "personal-context-setting", "op", "set", "values", args("enabled", false))));
        assertThat(notTheirs.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");

        events.clear();
        ToolHandler settings = tool("root", "EditSettings");
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return settings.execute(control, "call-1", "EditSettings", args("area", "personal-context-setting",
                        "op", "set", "values", args("enabled", false)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        relay.decide(awaitCard(running).id(), Decision.APPROVE, "root");
        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE target = 'setting:personal-context'",
                String.class)).containsExactly("off");

        assertThat(contexts.forTurn("ann").personMemories()).isEmpty();
        JsonNode refused = json(tool("ann", "EditContext").execute(control, "c", "EditContext", args("area",
                "personal-context", "op", "add", "values", args("kind", "SKILL", "name", "x", "description", "when",
                        "body", "y"))));
        assertThat(refused.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(refused.path("error").path("message").asText()).contains("System Admin").doesNotContain("roles");
        JsonNode read = json(tool("ann", "ListContexts").execute(control, "c", "ListContexts",
                args("area", "personal-context")));
        assertThat(read.path("data").path("value").path("enabled").asBoolean(true)).isFalse();
        assertThat(read.path("data").path("value").path("items")).as("what exists stays theirs to read").hasSize(1);
    }

    @Test
    void howTheAppAtSignInIsShownToTheDeploymentIsReadAndSetByASystemAdminOnly() throws Exception {
        JsonNode notTheirs = json(tool("ann", "EditSettings").execute(control, "c", "EditSettings",
                args("area", "start-app-view", "op", "set", "values", args("view", "fill"))));
        assertThat(notTheirs.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");

        events.clear();
        ToolHandler settings = tool("root", "EditSettings");
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return settings.execute(control, "call-1", "EditSettings", args("area", "start-app-view",
                        "op", "set", "values", args("view", "fill")));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        relay.decide(awaitCard(running).id(), Decision.APPROVE, "root");
        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE target = 'setting:start-app-view'",
                String.class)).containsExactly("fill");
        JsonNode read = json(tool("root", "ReadSettings").execute(control, "c", "ReadSettings",
                args("area", "start-app-view")));
        assertThat(read.path("data").path("value").path("view").asText()).isEqualTo("fill");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = 'startApp.view'");
    }

    @Test
    void theKeyThatCallsTheVoiceForTheDeploymentIsReadAndSetByASystemAdminOnly() throws Exception {
        assertThat(json(tool("ann", "EditSettings").execute(control, "c", "EditSettings",
                args("area", "voice-key", "op", "set", "values", args("key", "Alt+V")))).path("error").path("code").asText())
                .isEqualTo("NOT_AUTHORIZED");
        tool("ann", "ListContexts").execute(control, "c", "ListContexts", args("area", "deployment-import"));
        tool("ann", "ReadSettings").execute(control, "c", "ReadSettings", args("area", "allowances", "id", "root"));
        tool("ann", "ReadSettings").execute(control, "c", "ReadSettings", args("area", "llm-models"));
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'PERMISSION_REFUSED' AND actor = 'ann'",
                String.class)).containsExactlyInAnyOrder("role:SYSTEM_ADMIN", "role:SYSTEM_ADMIN", "role:ACCESS_ADMIN",
                SettingPermissions.LLM_CONFIGURE);

        JsonNode set = pressed("root", args("area", "voice-key", "op", "set", "values", args("key", "Alt+V")),
                Decision.APPROVE);
        assertThat(set.path("success").asBoolean()).as(set.toString()).isTrue();
        // The Audit Log writes a reason in the characters of a code only.
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE target = 'setting:voice-key'", String.class))
                .containsExactly("Alt_V");
        assertThat(json(tool("root", "ReadSettings").execute(control, "c", "ReadSettings", args("area", "voice-key")))
                .path("data").path("value").path("key").asText()).isEqualTo("Alt+V");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = 'voice.key'");
    }

    @Test
    void theWordsOfWaitingForTheDeploymentAreSetOneByOneByASystemAdminOnly() throws Exception {
        Map<String, Object> onceAMinute = args("voiceStillAfter", "60", "voiceStillEvery", "60");
        assertThat(json(tool("ann", "EditSettings").execute(control, "c", "EditSettings",
                args("area", "voice-waiting", "op", "set", "values", onceAMinute))).path("error").path("code").asText())
                .isEqualTo("NOT_AUTHORIZED");

        JsonNode set = pressed("root", args("area", "voice-waiting", "op", "set", "values", onceAMinute), Decision.APPROVE);
        assertThat(set.path("success").asBoolean()).as(set.toString()).isTrue();
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE target = 'setting:voice-waiting'", String.class))
                .containsExactly("takingOn-said.stillAfter-60.stillEvery-60");
        JsonNode read = json(tool("root", "ReadSettings").execute(control, "c", "ReadSettings", args("area", "voice-waiting")))
                .path("data").path("value");
        assertThat(read.path("voiceTakingOn").asText()).as("not named, so as it was").isEqualTo("said");
        assertThat(read.path("voiceStillEvery").asText()).isEqualTo("60");
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'voice.waiting.%'");
    }

    @Test
    void aUniverseAdminWhoReachesNoUniverseIsToldSo_andOneWithoutTheRoleIsToldOfTheRole() throws Exception {
        CustomContextApiCalls.person(jdbc, "uma", null, "UNIVERSE_ADMIN");

        JsonNode noUniverse = json(tool("uma", "ListContexts").execute(control, "c", "ListContexts",
                args("area", "people-context")));
        assertThat(noUniverse.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(noUniverse.path("error").path("message").asText()).contains("reaches no Universe");

        JsonNode noRole = json(tool("ann", "ListContexts").execute(control, "c", "ListContexts",
                args("area", "people-context")));
        assertThat(noRole.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    @Test
    void anotherPersonsItemIsEditedAndDeletedAfterACommitOfTheOwnersSet_soTheOwnerCanRestoreIt() throws Exception {
        CustomContextApiCalls.person(jdbc, "uma", 1L, "UNIVERSE_ADMIN");
        CustomContextApiCalls api = new CustomContextApiCalls(mvc);
        String id = api.personal("ann", "SKILL", "Totals", "when totals", "add a total row");

        JsonNode edited = pressed("uma", args("area", "people-context", "op", "update", "id", id, "values",
                args("owner", "ann", "body", "no total row")), Decision.APPROVE);
        assertThat(edited.path("success").asBoolean()).as(edited.toString()).isTrue();
        assertThat(edited.toString()).contains("no total row");
        assertThat(contexts.personal("ann")).extracting(i -> i.body()).containsExactly("no total row");
        assertThat(commits.log("ann")).extracting(c -> c.trigger()).containsExactly("BEFORE_AGENT_EDIT");

        JsonNode deleted = pressed("uma", args("area", "people-context", "op", "delete", "id", id, "values",
                args("owner", "ann")), Decision.APPROVE);
        assertThat(deleted.path("success").asBoolean()).as(deleted.toString()).isTrue();
        assertThat(contexts.personal("ann")).isEmpty();
        List<CustomContextApi.Commit> log = commits.log("ann");
        assertThat(log).hasSize(2);
        assertThat(commits.log("uma")).as("the owner's commits, not the admin's").isEmpty();

        commits.restore("ann", log.get(0).id());
        assertThat(contexts.personal("ann")).extracting(i -> i.body()).containsExactly("no total row");
        commits.restore("ann", log.get(1).id());
        assertThat(contexts.personal("ann")).extracting(i -> i.body()).containsExactly("add a total row");
    }

    @Test
    void aRefusedEditOfAnotherPersonsItemLeavesNoCommit() throws Exception {
        CustomContextApiCalls.person(jdbc, "uma", 1L, "UNIVERSE_ADMIN");
        CustomContextApiCalls api = new CustomContextApiCalls(mvc);
        String id = api.personal("ann", "SKILL", "Totals", "when totals", "add a total row");
        api.personal("ann", "SKILL", "Rounding", "when rounding", "round half up");

        JsonNode refused = pressed("uma", args("area", "people-context", "op", "update", "id", id, "values",
                args("owner", "ann", "name", "Rounding")), Decision.APPROVE);

        assertThat(refused.path("success").asBoolean()).as("the name is taken").isFalse();
        assertThat(contexts.personal("ann")).extracting(i -> i.name()).containsExactlyInAnyOrder("Totals", "Rounding");
        assertThat(commits.log("ann")).isEmpty();
    }

    // 옛 화면이 실릴 자리를 데이터 조회 agent 로 적은 줄 — 이 줄을 고칠 수 있는 서버는 이 서버뿐이다.
    @Test
    void anItemOfOnesOwnThatIsOffOrPlacedElsewhereIsChangedMovedHereAndDeletedByCards() throws Exception {
        QuviRows.memory(jdbc, 9_410_001L, "ann", "Old rule", "NL2SQL", "SCHEMA_LINKING,SQL_AGENT,LABEL", false, "v1");
        String id = "9410001";

        pressed("ann", args("area", "personal-context", "op", "update", "id", id, "values", args("body", "v2")),
                Decision.APPROVE);
        assertThat(contexts.personal("ann")).extracting(i -> i.body()).containsExactly("v2");
        assertThat(commits.log("ann")).extracting(c -> c.trigger()).containsExactly("BEFORE_AGENT_EDIT");

        JsonNode mixed = json(tool("ann", "EditContext").execute(control, "c", "EditContext", args("area",
                "personal-context", "op", "update", "id", id, "values", args("loadHere", true, "body", "v3"))));
        assertThat(mixed.path("success").asBoolean()).as("a move carries no other change").isFalse();

        pressed("ann", args("area", "personal-context", "op", "enable", "id", id), Decision.APPROVE);
        assertThat(contexts.notLoading("ann")).extracting(n -> n.missing()).containsExactly("PLACEMENT");
        JsonNode moved = pressed("ann", args("area", "personal-context", "op", "update", "id", id, "values",
                args("loadHere", true)), Decision.APPROVE);
        assertThat(moved.path("success").asBoolean()).as(moved.toString()).isTrue();
        assertThat(contexts.notLoading("ann")).isEmpty();
        assertThat(contexts.forTurn("ann").personMemories()).extracting(TurnCustomContext.Item::body)
                .containsExactly("v2");

        pressed("ann", args("area", "personal-context", "op", "delete", "id", id), Decision.APPROVE);
        assertThat(contexts.personal("ann")).isEmpty();
        assertThat(commits.log("ann")).as("a commit is taken before the deletion").hasSize(2);
    }

    @Test
    void aUniverseAdminMovesAnotherPersonsItemToLoadHere() throws Exception {
        CustomContextApiCalls.person(jdbc, "uma", 1L, "UNIVERSE_ADMIN");
        QuviRows.memory(jdbc, 9_410_051L, "ann", "Old rule", "NL2SQL", "SQL_AGENT", true, "v1");

        JsonNode moved = pressed("uma", args("area", "people-context", "op", "update", "id", "9410051", "values",
                args("owner", "ann", "loadHere", true)), Decision.APPROVE);

        assertThat(moved.path("success").asBoolean()).as(moved.toString()).isTrue();
        assertThat(contexts.notLoading("ann")).isEmpty();
    }

    @Test
    void aRequestIsApprovedByCardByAPersonWhoMayDecideAndNeverByItsOwnRequester() throws Exception {
        // wes 가 조직 항목을 만들어 달라는 Approval Request 를 낸다 — 쓰기만 가졌으니 기다린다.
        CustomContextApi.Change request = changes.request("wes",
                new CustomContextApi.ChangeInput("CREATE", null, "MEMORY", "House style",
                        "", "use the fiscal year", true));
        assertThat(request.state()).isEqualToIgnoringCase("PENDING");

        JsonNode own = pressed("wes", args("area", "approval-requests", "op", "approve", "id", request.id()),
                Decision.APPROVE);
        assertThat(own.path("success").asBoolean()).as("no self-decision").isFalse();
        assertThat(contexts.organization()).isEmpty();

        JsonNode approved = pressed("root", args("area", "approval-requests", "op", "approve", "id", request.id()),
                Decision.APPROVE);
        assertThat(approved.path("success").asBoolean()).as(approved.toString()).isTrue();
        assertThat(contexts.organization()).extracting(i -> i.name()).containsExactly("House style");
    }

    @Test
    void theCardThatApprovesARequestHoldsEveryValueItChanges() throws Exception {
        CustomContextApi.Change create = changes.requestPending("wes", new CustomContextApi.ChangeInput("CREATE", null,
                "SKILL", "house-style", "when writing a report", "use the fiscal year", false));
        assertThat(approvalCard(create)).containsExactly(
                List.of("name", "(none)", "house-style"),
                List.of("description", "(none)", "when writing a report"),
                List.of("on", "(none)", "false"),
                List.of("body", "(none)", "use the fiscal year"));
        String itemId = contexts.organization().get(0).id();

        CustomContextApi.Change edit = changes.requestPending("wes", new CustomContextApi.ChangeInput("EDIT", itemId,
                null, "report-style", "on every question", "use the calendar year", null));
        assertThat(approvalCard(edit)).containsExactly(
                List.of("name", "house-style", "report-style"),
                List.of("description", "when writing a report", "on every question"),
                List.of("body", "use the fiscal year", "use the calendar year"));

        CustomContextApi.Change on = changes.requestPending("wes",
                new CustomContextApi.ChangeInput("ON", itemId, null, null, null, null, null));
        assertThat(approvalCard(on)).containsExactly(
                List.of("on", "false", "true"),
                List.of("body", "use the calendar year", "use the calendar year"));
    }

    /** 승인 카드의 값 줄 — 신청 자체의 상태 줄(첫 줄)은 뺀다. 카드는 승인된다. */
    private List<List<String>> approvalCard(CustomContextApi.Change request) throws Exception {
        events.clear();
        CompletableFuture<String> running = start("root", args("area", "approval-requests", "op", "approve", "id",
                request.id()));
        Entry.Confirmation card = awaitCard(running);
        relay.decide(card.id(), Decision.APPROVE, "root");
        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
        return card.changes().stream().skip(1).map(c -> List.of(c.target(), c.from(), c.to())).toList();
    }

    @Test
    void theMemoryAndSkillAreasRideTheScreensOwnToolsAndLeaveTheirOwnWorkUntouched() throws Exception {
        var read = areaTools.mountRead(ListContextsTool.definition(), SettingBundle.CONTEXT);
        var edit = areaTools.mountEdit(EditContextTool.definition(), SettingBundle.CONTEXT);

        // 새 도구가 아니라 그 화면의 도구고, area 는 enum 이며, 영역을 부르면 쓰이지 않는 본래 인자는 required 에서 풀린다
        assertThat(read.getName()).isEqualTo("ListContexts");
        assertThat(edit.getName()).isEqualTo("EditContext");
        @SuppressWarnings("unchecked")
        Map<String, Object> area = (Map<String, Object>) ((Map<String, Object>) edit.getParameters().get("properties"))
                .get("area");
        assertThat((List<String>) area.get("enum")).containsExactlyInAnyOrder("personal-context", "approval-requests",
                "people-context", "deployment-import");
        assertThat(read.getParameters()).doesNotContainKey("required");
        assertThat(edit.getParameters()).doesNotContainKey("required");
        assertThat(edit.getDescription()).startsWith(EditContextTool.definition().getDescription());

        // area 가 없으면 본래 도구의 일이다
        String own = tool("ann", "ListContexts").execute(control, "c", "ListContexts", args("type", "memory"));
        assertThat(json(own).path("data").path("type").asText()).isEqualTo("memory");
        // area 가 있으면 영역이다 — 모든 영역이 비어 있어도 목록이 아니라 그 영역의 읽기다
        String area1 = tool("ann", "ListContexts").execute(control, "c", "ListContexts", args("area", "personal-context"));
        assertThat(json(area1).path("data").path("area").asText()).isEqualTo("personal-context");
    }

    @Test
    void aVersionExportAttachedToTheConversationIsImportedByCardAndOnlyBySystemAdmins() throws Exception {
        String file = "{\"universeId\": 1, \"tables\": []}";
        AreaFiles files = (name, max) -> "export.json".equals(name) ? file.getBytes()
                : failing();
        ToolGate gate = relay.gate("root", "conv-1", McpClient.none());
        ToolHandler edit = areaTools.mountEdit(new EditContextTool(edits, "root", gate), SettingBundle.CONTEXT, "root", gate,
                files);
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return edit.execute(control, "call-1", "EditContext", args("area", "deployment-import", "op", "run",
                        "values", args("file", "export.json")));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).contains("file", "universeId");

        relay.decide(card.id(), Decision.APPROVE, "root");
        // 알아보는 모양이 아닌 파일은 화면처럼 거절한다 — 카드를 눌러도 아무것도 만들지 않는다
        assertThat(json(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_custom_context_change", Integer.class)).isZero();

        // System Admin 이 아닌 사람은 이 영역을 열지 못한다
        ToolGate annGate = relay.gate("ann", "conv-1", McpClient.none());
        String refused = areaTools.mountEdit(new EditContextTool(edits, "ann", annGate), SettingBundle.CONTEXT, "ann",
                annGate, files).execute(control, "c", "EditContext", args("area", "deployment-import", "op", "run",
                        "values", args("file", "export.json")));
        assertThat(json(refused).path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    private static byte[] failing() {
        throw SettingRefusal.invalid("not in this conversation");
    }

    @Test
    void everyNewToolIsNamedReadOrEditAfterWhatItReaches() {
        assertThat(AreaTools.NAMES).allMatch(n -> n.matches("(Read|Edit)[A-Z][A-Za-z]+"))
                .containsExactlyInAnyOrder("ReadSettings", "EditSettings", "ReadPeople", "EditPeople", "ReadMarket", "EditMarket", "ReadApps", "EditApps", "ReadUsage");
    }
}
