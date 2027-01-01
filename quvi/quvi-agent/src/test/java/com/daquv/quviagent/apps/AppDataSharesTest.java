package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — sharing, narrowing or unsharing one's own app takes the Data Endpoints it reads along at the same width and no
 * others: what the data server refuses is named and leaves the app shared, a share made by hand is not taken away, and a Group
 * or somebody else's app opens none.
 *
 * Rule: QAP-I12 · MSF-IR11
 */
@SpringBootTest
@ExtendWith(InEnglish.class)
class AppDataSharesTest {

    private static final String A = "endpoint-00000000000a";
    private static final String B = "endpoint-00000000000b";

    /** The data server as its owner meets it: a share replaces the list whole, and one outsider refuses the call. */
    private static final class DataServer implements McpClient {
        private record Row(String owner, boolean writes, String visibility, List<String> users) {
        }

        private final Map<String, Row> rows = new LinkedHashMap<>();
        private final Set<String> universe = Set.of("op", "bo", "cy");
        private final List<String> updates = new ArrayList<>();
        private boolean sharesWithUniverse = true;
        private boolean down;

        void has(String id, String owner, boolean writes, String visibility, String... users) {
            rows.put(id, new Row(owner, writes, visibility, List.of(users)));
        }

        String share(String id) {
            Row row = rows.get(id);
            return row.visibility() + row.users();
        }

        @Override
        public List<McpToolSpec> listTools() {
            return List.of();
        }

        @Override
        @SuppressWarnings("unchecked")
        public McpCallResult call(String tool, Map<String, Object> args, McpAnswer answer) {
            if (down) {
                throw new McpClientException("connection refused");
            }
            if (tool.equals("ListDataEndpoints")) {
                ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
                ArrayNode list = out.putArray("endpoints");
                rows.forEach((id, row) -> {
                    ObjectNode item = list.addObject().put("endpointId", id).put("question", "Q of " + id);
                    if (!row.owner().equals("op")) {
                        item.put("owner", row.owner());
                    }
                    ObjectNode share = item.putObject("share").put("visibility", row.visibility());
                    share.set("users", JsonMappers.DEFAULT.valueToTree(row.users()));
                    if (row.writes()) {
                        item.putObject("write");
                    }
                });
                return new McpCallResult.Done(out.toString());
            }
            assertThat(tool).isEqualTo("UpdateDataEndpoint");
            assertThat(args).containsOnlyKeys("endpointId", "share");
            String id = (String) args.get("endpointId");
            Map<String, Object> share = (Map<String, Object>) args.get("share");
            String visibility = (String) share.get("visibility");
            List<String> users = (List<String>) share.getOrDefault("users", List.of());
            updates.add(id);
            if (visibility.equals("UNIVERSE") && !sharesWithUniverse) {
                throw new McpClientException("only a Universe Admin or System Admin can share a Data Endpoint with the whole "
                        + "Universe; nothing changed");
            }
            List<String> outside = users.stream().filter(u -> !universe.contains(u)).toList();
            if (!outside.isEmpty()) {
                throw new McpClientException("these accounts do not stand in this endpoint's Universe: "
                        + String.join(", ", outside) + " — nothing changed");
            }
            rows.put(id, new Row(rows.get(id).owner(), rows.get(id).writes(), visibility, users));
            return new McpCallResult.Done("{\"endpointId\":\"" + id + "\"}");
        }
    }

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AppDataShares shares;
    @Autowired
    private AppSaves saves;
    @Autowired
    private AppSharing sharing;

    private DataServer data;
    private ToolGate gate;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM quring_app_share_target");
        jdbc.update("DELETE FROM quring_app_share_group");
        jdbc.update("DELETE FROM quring_app");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
        for (String p : List.of("op", "bo", "cy", "outsider")) {
            TestPermissions.account(jdbc, p);
        }
        TestPermissions.role(jdbc, "op", "SYSTEM_ADMIN");
        data = new DataServer();
        gate = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { }).gate("op", "conv-1", data);
    }

    private void app(String owner, String id, String... endpoints) {
        saves.commit(saves.plan(owner, new AppSaves.Request(id, id, null, null, null,
                Map.of("quvi-data", List.of("CallDataEndpoint"))), draft(endpoints)));
    }

    private static Map<String, byte[]> draft(String... endpoints) {
        return Map.of("index.html", ("<script>const ids = '" + String.join(" ", endpoints) + "'; window.quvi.request("
                + "'tools/call', { name: 'CallDataEndpoint', arguments: {} });</script>").getBytes(StandardCharsets.UTF_8));
    }

    private AppDataShares.Outcome share(String id, String visibility, String... users) {
        AppDataShares.Plan plan = shares.plan("op", id, visibility, List.of(users), List.of(), gate);
        sharing.share("op", id, visibility, List.of(users), List.of());
        return shares.apply(plan, gate);
    }

    private AppDataShares.Outcome shareToGroup(String id, long group) {
        List<String> groups = List.of(String.valueOf(group));
        AppDataShares.Plan plan = shares.plan("op", id, "GROUPS", null, groups, gate);
        sharing.share("op", id, "GROUPS", List.of(), groups);
        return shares.apply(plan, gate);
    }

    @Test
    void sharingWithEveryoneOpensTheOwnersEndpointsTheAppReadsAndNoOther() {
        data.has(A, "op", false, "PERSONAL");
        data.has(B, "bo", false, "USERS", "op");
        data.has("endpoint-00000000000c", "op", false, "PERSONAL");
        app("op", "board", A, B);

        AppDataShares.Plan plan = shares.plan("op", "board", "ALL", null, null, gate);
        assertThat(plan.steps()).singleElement().satisfies(s -> {
            assertThat(s.label()).contains(A, "Q of " + A);
            assertThat(s.now().said()).isEqualTo("only you");
            assertThat(s.to().said()).isEqualTo("everyone in its Universe");
        });
        assertThat(plan.effect()).contains("under their own rights");
        assertThat(plan.warning()).contains(B, "not yours");
        assertThat(data.updates).as("nothing is opened before the person confirms").isEmpty();

        AppDataShares.Outcome done = share("board", "ALL");
        assertThat(done.dataEndpointsShared()).containsExactly(A);
        assertThat(done.dataEndpointsNotShared()).singleElement().asString().contains(B);
        assertThat(data.share(A)).isEqualTo("UNIVERSE[]");
        assertThat(data.share("endpoint-00000000000c")).isEqualTo("PERSONAL[]");
        assertThat(share("board", "ALL").dataEndpointsShared()).as("already open").isEmpty();
        assertThat(data.updates).containsExactly(A);
    }

    @Test
    void chosenAccountsAreAddedToAHandMadeListAndOnlyTheyAreTakenAwayAgain() {
        data.has(A, "op", false, "USERS", "cy");
        app("op", "board", A);

        AppDataShares.Outcome done = share("board", "USERS", "bo", "outsider");
        assertThat(data.share(A)).isEqualTo("USERS[cy, bo]");
        assertThat(done.dataEndpointsShared()).containsExactly(A);
        assertThat(done.dataEndpointsNotShared()).singleElement().asString().contains("outsider").doesNotContain("bo");
        assertThat(done.next()).isNotNull();

        assertThat(share("board", "PERSONAL").dataEndpointsNarrowed()).containsExactly(A);
        assertThat(data.share(A)).isEqualTo("USERS[cy]");
    }

    @Test
    void unsharingClosesWhatTheAppOpenedUnlessAnotherSharedAppReadsIt() {
        data.has(A, "op", false, "PERSONAL");
        data.has(B, "op", false, "PERSONAL");
        app("op", "board", A, B);
        app("op", "other", B);
        share("board", "ALL");
        share("other", "USERS", "bo");

        AppDataShares.Outcome done = share("board", "PERSONAL");

        assertThat(done.dataEndpointsNarrowed()).containsExactly(A);
        assertThat(data.share(A)).isEqualTo("PERSONAL[]");
        assertThat(data.share(B)).isEqualTo("UNIVERSE[]");
        assertThat(share("other", "PERSONAL").dataEndpointsNarrowed())
                .as("shared to one account by this app, so the wider share is not its to take").isEmpty();
    }

    @Test
    void aGroupAndSomebodyElsesAppOpenNothingAndAreTold() {
        data.has(A, "op", false, "PERSONAL");
        app("op", "mine", A);
        app("bo", "bos", A);

        AppDataShares.Plan group = shares.plan("op", "mine", "GROUPS", null, List.of("1"), gate);
        AppDataShares.Plan others = shares.plan("op", "bos", "ALL", null, null, gate);

        assertThat(group.steps()).isEmpty();
        assertThat(group.warning()).contains(A, "Group");
        assertThat(others.steps()).isEmpty();
        assertThat(others.warning()).contains(A, "only its owner");
        assertThat(shares.apply(others, gate).next()).contains("owner");
        assertThat(data.updates).isEmpty();
    }

    @Test
    void narrowingToAGroupClosesWhatTheAppOpenedAndUnsharingAfterwardsLeavesNothingOpen() {
        long group = GroupRows.group(jdbc, "team");
        GroupRows.member(jdbc, group, "op");
        data.has(A, "op", false, "PERSONAL");
        data.has(B, "op", false, "USERS", "cy");
        app("op", "board", A);
        app("op", "list", B);

        share("board", "ALL");
        AppDataShares.Outcome fromAll = shareToGroup("board", group);
        assertThat(fromAll.dataEndpointsNarrowed()).containsExactly(A);
        assertThat(fromAll.dataEndpointsNotShared()).singleElement().asString().contains(A, "Group");
        assertThat(data.share(A)).isEqualTo("PERSONAL[]");
        share("board", "PERSONAL");
        assertThat(data.share(A)).isEqualTo("PERSONAL[]");

        share("list", "USERS", "bo");
        assertThat(data.share(B)).isEqualTo("USERS[cy, bo]");
        assertThat(shareToGroup("list", group).dataEndpointsNarrowed()).containsExactly(B);
        assertThat(data.share(B)).as("the share made by hand stays").isEqualTo("USERS[cy]");
        share("list", "PERSONAL");
        assertThat(data.share(B)).isEqualTo("USERS[cy]");
    }

    @Test
    void narrowingToAGroupKeepsWhatAnotherSharedAppReads() {
        long group = GroupRows.group(jdbc, "team");
        GroupRows.member(jdbc, group, "op");
        data.has(A, "op", false, "PERSONAL");
        app("op", "board", A);
        app("op", "other", A);
        share("board", "ALL");
        share("other", "ALL");

        AppDataShares.Outcome done = shareToGroup("board", group);
        assertThat(done.dataEndpointsNarrowed()).isEmpty();
        assertThat(done.dataEndpointsNotShared()).singleElement().asString().contains(A, "Group");
        assertThat(data.share(A)).isEqualTo("UNIVERSE[]");
    }

    @Test
    void whatTheDataServerRefusesIsNamedAndTheAppStaysShared() {
        data.has(A, "op", false, "PERSONAL");
        data.sharesWithUniverse = false;
        app("op", "board", A);

        AppDataShares.Outcome refused = share("board", "ALL");
        assertThat(refused.dataEndpointsShared()).isEmpty();
        assertThat(refused.dataEndpointsNotShared()).singleElement().asString().contains(A, "System Admin");
        assertThat(sharing.sharingOf("op", "board").orElseThrow().app().visibility()).isEqualTo(AppVisibility.ALL);

        data.down = true;
        AppDataShares.Plan down = shares.plan("op", "board", "USERS", List.of("bo"), null, gate);
        assertThat(down.steps()).isEmpty();
        assertThat(down.warning()).contains(A, "could not be read");
    }

    @Test
    void aWriteIsNamedAsOneAndAMovedReportsWriteStaysClosed() {
        data.has(A, "op", true, "PERSONAL");
        app("op", "board", A);
        assertThat(shares.plan("op", "board", "ALL", null, null, gate).steps()).singleElement()
                .satisfies(s -> assertThat(s.label()).contains("which changes data"));

        Map<String, byte[]> moved = new LinkedHashMap<>(draft());
        moved.put("report-datasets.js", "window.x = {\"datasets\":{}};".getBytes(StandardCharsets.UTF_8));
        saves.commit(saves.planConverted("op", new AppSaves.Request("moved", "Moved", null, null, null,
                Map.of("quvi-data", List.of("CallDataEndpoint")), List.of(A), null), moved));
        AppDataShares.Plan plan = shares.plan("op", "moved", "ALL", null, null, gate);
        assertThat(plan.steps()).isEmpty();
        assertThat(plan.warning()).contains(A, "it writes");
    }

    @Test
    void aSaveThatNamesARangeOpensThemAndOneThatDoesNotOnlyTells() {
        data.has(A, "op", false, "PERSONAL");
        AppSaves.Plan first = saves.plan("op", new AppSaves.Request("board", "Board", "ALL", null, null,
                Map.of("quvi-data", List.of("CallDataEndpoint"))), draft(A));
        AppDataShares.Plan plan = saves.dataPlan(first, gate);
        saves.commit(first);
        assertThat(saves.shareData(plan, gate).dataEndpointsShared()).containsExactly(A);

        data.has(B, "op", false, "PERSONAL");
        AppDataShares.Plan again = saves.dataPlan(saves.plan("op", new AppSaves.Request("board", "Board", null, null, null,
                Map.of("quvi-data", List.of("CallDataEndpoint"))), draft(A, B)), gate);
        assertThat(again.steps()).isEmpty();
        assertThat(again.warning()).contains(B).doesNotContain(A);
    }
}
