package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.EditAreasTool;
import com.daquv.quviagent.areas.SettingAreas;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcpregistry.OutsidePersonalServers;
import com.daquv.quviagent.mcpregistry.PersonalMcpServers;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * boundary — a person registers an MCP Server of their own by conversation alone: the key goes only from the card to the
 * server, nothing is sent to the address before they press, and what the deployment lets people register is changed by a
 * System Admin only.
 *
 * Rule: MSV-I21 · MSV-I20
 */
@SpringBootTest(properties = {"test.llm.model-type=vllm", "test.llm.model=test-model"})
@Import(OutsidePersonalServers.class)
class MyMcpServersAreaTest {

    private static final String KEY = OutsidePersonalServers.KEY;

    @Autowired
    private MyMcpServersArea area;
    @Autowired
    private PersonalMcpServersArea limits;
    @Autowired
    private PersonalMcpServers personal;
    @Autowired
    private OutsidePersonalServers.Handle outside;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private Relay relay;
    private WorkflowControl control;
    private EditAreasTool tool;

    @BeforeEach
    void setUp() {
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ann");
        outside.reset();
        outside.setting("privateAddresses", "true");
        outside.accepts = KEY;
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        control = new WorkflowControl("workflow-1", events::add);
        tool = new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(List.of(area)), "ann",
                relay.gate("ann", "conv-1", McpClient.none()));
    }

    @AfterEach
    void leaveNothing() {
        outside.clear();
    }

    private Map<String, Object> add(Object key) {
        return Map.of("area", "my-mcp-servers", "op", "add", "id", "notes", "values",
                Map.of("address", OutsidePersonalServers.ADDRESS, "key", key));
    }

    private String pressed(Map<String, Object> args, CardSecrets secrets) throws Exception {
        events.clear();
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> tool.execute(control, "call-1", "EditSettings", args));
        Entry.Confirmation card = null;
        for (int i = 0; i < 1000 && card == null; i++) {
            card = events.stream().filter(OrchestratorEvent.EntryStarted.class::isInstance)
                    .map(e -> ((OrchestratorEvent.EntryStarted) e).entry()).filter(Entry.Confirmation.class::isInstance)
                    .map(Entry.Confirmation.class::cast).findFirst().orElse(null);
            Thread.sleep(10);
        }
        assertThat(card).as("a card was put up").isNotNull();
        assertThat(outside.authorizations).as("nothing is sent before the press").isEmpty();
        relay.decide(card.id(), Decision.APPROVE, "ann", secrets);
        return running.get(20, TimeUnit.SECONDS);
    }

    @Test
    void theKeyGoesFromTheCardToTheServerAndIsNowhereInTheConversation() throws Exception {
        String result = pressed(add(Map.of("secret", true)), new CardSecrets(Map.of("key", KEY)));

        assertThat(ToolResponse.errorCode(result)).isNull();
        assertThat(result).contains("my_notes").doesNotContain(KEY);
        assertThat(events.toString()).doesNotContain(KEY);
        assertThat(outside.authorizations).isNotEmpty().allMatch(("Bearer " + KEY)::equals);
        assertThat(area.read("ann").toString()).contains("my_notes", "connected=true").doesNotContain(KEY);
        assertThat(personal.of("ann")).hasSize(1);

        outside.authorizations.clear();
        assertThat(ToolResponse.errorCode(pressed(Map.of("area", "my-mcp-servers", "op", "delete", "id", "my_notes"),
                CardSecrets.NONE))).isNull();
        assertThat(personal.list("ann")).isEmpty();
    }

    @Test
    void aKeyWrittenAsAnArgumentIsRefusedWithNoCard() {
        String result = tool.execute(control, "call-1", "EditSettings", add(KEY));

        assertThat(ToolResponse.errorCode(result)).isNotNull();
        assertThat(events).isEmpty();
        assertThat(outside.authorizations).isEmpty();
    }

    @Test
    void onlyASystemAdminChangesWhatPeopleMayRegister() {
        SettingEdit edit = new SettingEdit("set", null, Map.of("allowedHosts", "API.example.com, *.partner.example"));
        assertThat(limits.mayRead("ann")).isFalse();
        assertThatThrownBy(() -> limits.apply("ann", edit, CardSecrets.NONE)).isInstanceOf(SettingRefusal.class);

        TestPermissions.role(jdbc, "ann", "SYSTEM_ADMIN");
        assertThat(limits.apply("ann", edit, CardSecrets.NONE)).isEqualTo(Map.of("enabled", true, "allowedHosts",
                "api.example.com, *.partner.example", "privateAddresses", true));
        assertThatThrownBy(() -> limits.plan("ann", new SettingEdit("set", null, Map.of("allowedHosts", "https://x/y"))))
                .isInstanceOf(SettingRefusal.class);
        assertThat(limits.apply("ann", new SettingEdit("set", null, Map.of("allowedHosts", "")), CardSecrets.NONE))
                .isEqualTo(Map.of("enabled", true, "allowedHosts", "", "privateAddresses", true));
    }
}
