package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaFiles;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the apps screen is worked in conversation through the screen's own service, as the person and behind a card
 * they press: an organization app is published only by someone holding the publish permission and leaves the same audit
 * line as the screen, a copy and its sharing are the person's own, and pins, the star and folders are kept for the person
 * who pressed and nobody else.
 *
 * Rule: AGH-I35 · QAP-C2
 */
@SpringBootTest
@ExtendWith(InEnglish.class)
class AppsAreasTest {

    private static final String NOTES = "{\"id\":\"notes\",\"name\":\"Notes\",\"files\":{\"index.html\":\"<p>1</p>\"}}";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private AppStore store;
    @Autowired
    private AppSaves saves;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final AreaFiles files = (name, max) -> NOTES.getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_app_mark");
        jdbc.update("DELETE FROM quring_app_star");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_folders'");
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app");
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type = 'app_bundle'");
        jdbc.update("DELETE FROM quring_app_bundle");
        jdbc.update("DELETE FROM quring_audit_log");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        TestPermissions.grant(jdbc, "ada", AppPermissions.APP_PUBLISH);
        for (String p : List.of("ada", "bo", "cy")) {
            TestPermissions.account(jdbc, p);
            jdbc.update("UPDATE quvi_user SET universe_id = 1 WHERE user_id = ?", p);
            GroupRows.reach(jdbc, p, 1L);
        }
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    private ToolHandler tool(String person, String name) {
        ToolGate gate = relay.gate(person, "conv-1", McpClient.none());
        return areaTools.handlers(person, gate, files).stream().filter(h -> h.canHandle(name)).findFirst().orElseThrow();
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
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

    private JsonNode edit(String person, Map<String, Object> arguments) throws Exception {
        events.clear();
        ToolHandler tool = tool(person, "EditApps");
        CompletableFuture<String> running = InEnglish.async(() -> {
            try {
                return tool.execute(control, "call-1", "EditApps", arguments);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        String early = null;
        for (int i = 0; i < 40 && early == null; i++) {
            Thread.sleep(25);
            if (running.isDone() && events.isEmpty()) {
                early = running.get();
            }
            if (!events.isEmpty()) {
                break;
            }
        }
        if (early != null) {
            return JsonMappers.DEFAULT.readTree(early);
        }
        Entry.Confirmation card = awaitCard(running);
        relay.decide(card.id(), Decision.APPROVE, person);
        return JsonMappers.DEFAULT.readTree(running.get(10, TimeUnit.SECONDS));
    }

    private JsonNode read(String person, String area) throws Exception {
        return JsonMappers.DEFAULT.readTree(tool(person, "ReadApps").execute(control, "call-r", "ReadApps", args("area", area)));
    }

    @Test
    void anOrganizationAppIsPublishedOnlyByThePublisherThenCopiedSharedAndDeletedAsTheirOwn() throws Exception {
        assertThat(areaTools.offered("bo")).contains(SettingBundle.APPS);

        JsonNode refused = edit("bo", args("area", "organization-apps", "op", "add", "values", args("file", "notes.json")));
        assertThat(refused.path("success").asBoolean()).as("without the publish permission").isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isZero();

        JsonNode published = edit("ada", args("area", "organization-apps", "op", "add", "values", args("file", "notes.json")));
        assertThat(published.path("success").asBoolean()).as(published.toString()).isTrue();
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'APP_CHANGED' AND actor = 'ada'"
                + " AND target = 'app:notes'", String.class)).containsExactly("create");

        JsonNode copied = edit("bo", args("area", "apps", "op", "add", "values", args("from", "notes")));
        assertThat(copied.path("success").asBoolean()).as(copied.toString()).isTrue();
        String mine = jdbc.queryForObject("SELECT app_id FROM quring_app WHERE owner_user_id = 'bo'", String.class);

        JsonNode wide = edit("bo", args("area", "apps", "op", "update", "id", mine, "values", args("visibility", "ALL")));
        assertThat(wide.path("success").asBoolean()).as("only an operator shares with everyone, as on the screen").isFalse();
        JsonNode shared = edit("bo", args("area", "apps", "op", "update", "id", mine, "values",
                args("visibility", "USERS", "sharedWith", List.of("cy"))));
        assertThat(shared.path("success").asBoolean()).as(shared.toString()).isTrue();
        assertThat(jdbc.queryForObject("SELECT visibility FROM quring_app WHERE app_id = ?", String.class, mine))
                .isEqualTo("USERS");

        JsonNode byOther = edit("cy", args("area", "apps", "op", "delete", "id", mine));
        assertThat(byOther.path("success").asBoolean()).as("a person who only reads it does not delete it").isFalse();
        JsonNode deleted = edit("bo", args("area", "apps", "op", "delete", "id", mine));
        assertThat(deleted.path("success").asBoolean()).as(deleted.toString()).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app WHERE app_id = ? AND deleted_at IS NULL", Integer.class, mine)).isZero();
    }

    @Test
    void anIconIsChangedByTheOwnerOrThePublisherAndTheRestOfTheAppStays() throws Exception {
        edit("ada", args("area", "organization-apps", "op", "add", "values", args("file", "notes.json")));
        edit("bo", args("area", "apps", "op", "add", "values", args("from", "notes")));
        String mine = jdbc.queryForObject("SELECT app_id FROM quring_app WHERE owner_user_id = 'bo'", String.class);
        String before = jdbc.queryForObject("SELECT bundle_hash FROM quring_app WHERE app_id = ?", String.class, mine);

        JsonNode unknown = edit("bo", args("area", "apps", "op", "update", "id", mine, "values", args("icon", "no-such")));
        assertThat(unknown.path("success").asBoolean()).as("a name that is no icon").isFalse();

        JsonNode changed = edit("bo", args("area", "apps", "op", "update", "id", mine, "values",
                args("icon", "utensils", "visibility", "USERS", "sharedWith", List.of("cy"))));
        assertThat(changed.path("success").asBoolean()).as(changed.toString()).isTrue();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM quring_app WHERE app_id = ?", mine);
        assertThat(row).containsEntry("icon", "utensils").containsEntry("visibility", "USERS");
        Map<String, String> old = store.bundleFiles(before).orElseThrow();
        Map<String, String> now = store.bundleFiles((String) row.get("bundle_hash")).orElseThrow();
        assertThat(now.get("manifest.json")).as("it goes where the manifest goes: a copy, an export").contains("\"utensils\"");
        assertThat(now.get("index.html")).isEqualTo(old.get("index.html"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app_report_version WHERE app_id = ?", Integer.class, mine))
                .as("the definition it replaced, and this one").isEqualTo(2);

        assertThat(edit("cy", args("area", "apps", "op", "update", "id", mine, "values", args("icon", "star")))
                .path("success").asBoolean()).as("a person who only reads it").isFalse();
        assertThat(edit("bo", args("area", "organization-apps", "op", "update", "id", "notes", "values",
                args("icon", "star"))).path("success").asBoolean()).as("without the publish permission").isFalse();
        JsonNode published = edit("ada", args("area", "organization-apps", "op", "update", "id", "notes", "values",
                args("icon", "clipboard-list")));
        assertThat(published.path("success").asBoolean()).as(published.toString()).isTrue();
        assertThat(jdbc.queryForObject("SELECT icon FROM quring_app WHERE app_id = 'notes'", String.class))
                .isEqualTo("clipboard-list");
    }

    @Test
    void theVoiceOfAnAppIsSetByItsOwnerAloneAndTheCopyKeepsIt() throws Exception {
        edit("ada", args("area", "organization-apps", "op", "add", "values", args("file", "notes.json")));
        JsonNode published = edit("ada", args("area", "organization-apps", "op", "update", "id", "notes", "values",
                args("voiceName", "Charon")));
        assertThat(published.path("success").asBoolean()).as(published.toString()).isTrue();
        edit("bo", args("area", "apps", "op", "add", "values", args("from", "notes")));
        String mine = jdbc.queryForObject("SELECT app_id FROM quring_app WHERE owner_user_id = 'bo'", String.class);
        assertThat(manifest(mine)).as("a copy keeps it").contains("\"voice\":{\"name\":\"Charon\"}");

        assertThat(edit("bo", args("area", "apps", "op", "update", "id", mine, "values", args("voiceTone", "sad")))
                .path("success").asBoolean()).as("no such tone").isFalse();
        JsonNode toned = edit("bo", args("area", "apps", "op", "update", "id", mine, "values",
                args("voiceTone", "calm", "visibility", "USERS", "sharedWith", List.of("cy"))));
        assertThat(toned.path("success").asBoolean()).as(toned.toString()).isTrue();
        assertThat(manifest(mine)).contains("\"voice\":{\"name\":\"Charon\",\"tone\":\"calm\"}");

        edit("bo", args("area", "apps", "op", "update", "id", mine, "values", args("icon", "star")));
        assertThat(manifest(mine)).as("a change of the icon leaves it").contains("\"star\"", "\"calm\"");
        assertThat(edit("cy", args("area", "apps", "op", "update", "id", mine, "values", args("voiceTone", "fast")))
                .path("success").asBoolean()).as("a person who only reads it").isFalse();
        assertThat(edit("bo", args("area", "organization-apps", "op", "update", "id", "notes", "values",
                args("voiceTone", "fast"))).path("success").asBoolean()).as("without the publish permission").isFalse();

        Map<String, Object> none = args("voiceName", null, "voiceTone", null);
        assertThat(edit("bo", args("area", "apps", "op", "update", "id", mine, "values", none)).path("success").asBoolean()).isTrue();
        assertThat(manifest(mine)).doesNotContain("voice");
    }

    private String manifest(String id) {
        String hash = jdbc.queryForObject("SELECT bundle_hash FROM quring_app WHERE app_id = ?", String.class, id);
        return store.bundleFiles(hash).orElseThrow().get("manifest.json");
    }

    @Test
    void pinsTheStarAndFoldersAreKeptForThePersonWhoPressedOnly() throws Exception {
        edit("ada", args("area", "organization-apps", "op", "add", "values", args("file", "notes.json")));

        assertThat(edit("bo", args("area", "app-pins", "op", "add", "id", "notes")).path("success").asBoolean()).isTrue();
        assertThat(edit("bo", args("area", "app-star", "op", "set", "id", "notes")).path("success").asBoolean()).isTrue();
        assertThat(edit("bo", args("area", "app-folders", "op", "set", "values", args("folders", List.of(
                args("id", "work", "name", "Work", "appIds", List.of("notes")))))).path("success").asBoolean()).isTrue();

        String boSees = read("bo", "app-pins").toString();
        assertThat(boSees).contains("notes").contains("Work");
        assertThat(read("cy", "app-pins").toString()).as("another person's marks are not shown").doesNotContain("Work")
                .doesNotContain("\"starred\":\"notes\"");

        assertThat(edit("bo", args("area", "app-pins", "op", "add", "id", "ledger")).path("success").asBoolean()).isTrue();
        assertThat(edit("bo", args("area", "app-pins", "op", "set", "values", args("appIds", List.of("notes", "ledger"))))
                .path("success").asBoolean()).isTrue();
        assertThat(read("bo", "app-pins").toString()).contains("\"pinned\":[\"notes\",\"ledger\"]");

        JsonNode bad = edit("bo", args("area", "app-folders", "op", "set", "values", args("folders", List.of(
                args("id", "work", "name", "", "appIds", List.of())))));
        assertThat(bad.path("success").asBoolean()).as("a folder without a name is refused as the screen refuses it").isFalse();
        assertThat(read("bo", "app-folders").toString()).contains("Work");

        assertThat(edit("bo", args("area", "app-pins", "op", "delete", "id", "notes")).path("success").asBoolean()).isTrue();
        assertThat(edit("bo", args("area", "app-star", "op", "delete")).path("success").asBoolean()).isTrue();
        assertThat(read("bo", "app-pins").path("value").toString()).doesNotContain("\"starred\":\"notes\"");
    }

    @Test
    void aSharedAppIsHiddenAndShownAgainInConversationAndAnOperatorsReadTellsWhatWasNeverShared() throws Exception {
        TestPermissions.role(jdbc, "cy", "SYSTEM_ADMIN");
        edit("ada", args("area", "organization-apps", "op", "add", "values", args("file", "notes.json")));
        edit("bo", args("area", "apps", "op", "add", "values", args("from", "notes")));
        String bos = jdbc.queryForObject("SELECT app_id FROM quring_app WHERE owner_user_id = 'bo'", String.class);

        assertThat(read("cy", "apps").toString()).as("read only as an operator").contains("\"byRole\":true");
        assertThat(edit("cy", args("area", "hidden-apps", "op", "add", "id", bos)).path("success").asBoolean()).isFalse();

        edit("bo", args("area", "apps", "op", "update", "id", bos, "values",
                args("visibility", "USERS", "sharedWith", List.of("ada"))));
        JsonNode hidden = edit("ada", args("area", "hidden-apps", "op", "add", "id", bos));
        assertThat(hidden.path("success").asBoolean()).as(hidden.toString()).isTrue();
        assertThat(read("ada", "apps").toString()).contains("\"hidden\":true").doesNotContain("byRole");

        assertThat(edit("ada", args("area", "hidden-apps", "op", "delete", "id", bos)).path("success").asBoolean()).isTrue();
        assertThat(read("ada", "apps").toString()).doesNotContain("\"hidden\":true");
    }

    @Test
    void aDataEndpointThatDoesNotFollowTheSharingIsNamedOnTheCardAndInTheAnswer() throws Exception {
        saves.commit(saves.plan("bo", new AppSaves.Request("board", "Board", null, null, null,
                Map.of("quvi-data", List.of("ReadDataEndpoint"))), Map.of("index.html", ("<script>const id = 'endpoint-0a1b2c3d4e5f'; "
                + "window.quvi.request('tools/call', { name: 'ReadDataEndpoint', arguments: { endpointId: id } });</script>")
                .getBytes(StandardCharsets.UTF_8))));

        JsonNode shared = edit("bo", args("area", "apps", "op", "update", "id", "board", "values",
                args("visibility", "USERS", "sharedWith", List.of("cy"))));
        assertThat(shared.path("success").asBoolean()).as(shared.toString()).isTrue();
        assertThat(shared.toString()).contains("\"dataEndpointsNotShared\":[\"endpoint-0a1b2c3d4e5f: ").contains("\"next\"");
        assertThat(events.toString()).contains("Not every Data Endpoint the app reads")
                .doesNotContain("can still see and change this app");

        JsonNode closed = edit("bo", args("area", "apps", "op", "update", "id", "board", "values", args("visibility", "PERSONAL")));
        assertThat(closed.path("success").asBoolean()).as("a data server that cannot be asked does not keep the app shared").isTrue();
        assertThat(closed.toString()).contains("\"visibility\":\"PERSONAL\"");
        assertThat(events.toString()).as("the card that narrows the app says who still reaches it")
                .contains("A Universe Admin or System Admin can still see and change this app.");
    }

    @Test
    void nothingIsPublishedBeforeTheCardIsPressed() throws Exception {
        ToolHandler tool = tool("ada", "EditApps");
        CompletableFuture<String> running = InEnglish.async(() -> {
            try {
                return tool.execute(control, "call-1", "EditApps",
                        args("area", "organization-apps", "op", "add", "values", args("file", "notes.json")));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isZero();
        relay.decide(card.id(), Decision.REJECT, "ada");
        assertThat(JsonMappers.DEFAULT.readTree(running.get(10, TimeUnit.SECONDS)).path("error").path("code").asText())
                .isEqualTo("CONFIRMATION_REJECTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_app", Integer.class)).isZero();
    }
}
