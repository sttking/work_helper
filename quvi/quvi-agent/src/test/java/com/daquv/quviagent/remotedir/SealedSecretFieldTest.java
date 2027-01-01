package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.areas.EditAreasTool;
import com.daquv.quviagent.areas.GetAreasTool;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingAreas;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingField;
import com.daquv.quviagent.areas.SettingPlan;
import com.daquv.quviagent.atrest.AgeIdentityTest;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.pccall.PcCalls;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — a secret that stands on a server reaches a secret field of a setting by one approval and nobody sees it: the card names
 * the server, the command, the field and the length, a rejected card writes nothing, the value is in no tool result, conversation
 * entry, log or audit line, and a text made for another field, person or conversation is not taken.
 *
 * Rule: AGH-I35, SEC-I8, RD-I31
 */
class SealedSecretFieldTest {

    // Made by age 1.2.1 to AgeIdentityTest.RECIPIENT with the command the area's read gives; the values are made up.
    private static final String ONE_LINE = """
            -----BEGIN AGE ENCRYPTED FILE-----
            YWdlLWVuY3J5cHRpb24ub3JnL3YxCi0+IFgyNTUxOSBsRUQwczFRMXFjc0d0MWQz
            NTVmb0ZFVEhSVGg1OW5naHAxUHg1cThjY0E4ClVXR3pIbUNmMWlERUxJYnBFU0M3
            cGZUUmFZZE5jNTRzSUV6UXQyYXkrRVkKLS0tIGIvNjVPL2kzdHdWQ0VHNDJnRW8r
            MzZKODB0R1pLNHpvSHVLMWFKVzZJVzAKlANrgetmTOpYCjA9FWJRC+6ZJMYE87wL
            VYl1R03/razrzc/bVwnclzZ0zily6JqjsELKdDU1tmmpXI99BMyNLoi20A==
            -----END AGE ENCRYPTED FILE-----""";
    private static final String ONE_LINE_ID = "7e0246bae4bcc116412a";
    private static final String NO_VALUE = """
            -----BEGIN AGE ENCRYPTED FILE-----
            YWdlLWVuY3J5cHRpb24ub3JnL3YxCi0+IFgyNTUxOSBZQnJMUWkwWTBMOEI4eHR3
            YTFCVHVaMlBRS3RFQzlmOVZyY0FkSldLbkVjCktvaWlvTWJ3M2FvcGFRdXhBaVpJ
            Y0VQaVBHSUhkb0lHZ3FhcndzckVadDAKLS0tIDl0ejBkMkF4ZEJaLytYZitQQm9Y
            MG5wUmtvaGZ1M0Z3SHBGcXRIWmtPSWsKti9NZDnkxYzpPCv7SesD9UeabmYYas2Q
            s0U9+E4TuPmiIh9w8n1fb80h67NLKT4kaVfQ
            -----END AGE ENCRYPTED FILE-----""";
    private static final String NO_VALUE_ID = "2524b8aaeae325c28fcd";
    private static final String TWO_LINES = """
            -----BEGIN AGE ENCRYPTED FILE-----
            YWdlLWVuY3J5cHRpb24ub3JnL3YxCi0+IFgyNTUxOSBqRVdKRk4wVm5idFd2dDFK
            R2VmYWRyeFgyQmI4amJXeUsyWW9xNVZ1RTBRCkpKbGZWTUlDOVpUU0w1b0hZblpE
            VW1lTERCZFo1SlJhNE9qbytnbFMzM0kKLS0tIE13TWp2bi9pQWZsUGJrem1yNXM2
            cDhCcEZuU3dPRmRuL3NjNFVWVGRTR1EKFmVXgE9rQVZl4+lDouazS4mhbBJ7uEhc
            2XyIdioquVIyn4I1I/9BKzseIfakeDLsMaxRkiUidVQ12JR1hPQyphg=
            -----END AGE ENCRYPTED FILE-----""";
    private static final String TWO_LINES_ID = "bc9bc407e4d3a1595386";
    private static final String VALUE = "zz-fake-token-1";

    /** Two secret fields, one of which has the slot the texts name. */
    private static final class Notes implements SettingArea {
        final List<Map<String, String>> written = new CopyOnWriteArrayList<>();

        @Override
        public String name() {
            return "sealed-notes";
        }

        @Override
        public SettingBundle bundle() {
            return SettingBundle.SETTINGS;
        }

        @Override
        public String summary() {
            return "A note";
        }

        @Override
        public String screen() {
            return "Settings, Notes";
        }

        @Override
        public boolean mayRead(String person) {
            return true;
        }

        @Override
        public boolean mayEdit(String person) {
            return true;
        }

        @Override
        public Set<String> ops() {
            return Set.of("set", "test");
        }

        @Override
        public List<SettingField> fields() {
            return List.of(SettingField.of("title", "string", "The title"), SettingField.secret("token", "A token"),
                    SettingField.secret("password", "Another"));
        }

        @Override
        public Object read(String person) {
            return Map.of();
        }

        @Override
        public SettingPlan plan(String person, SettingEdit edit) {
            List<ConfirmCard.Change> changes = new ArrayList<>();
            for (String field : List.of("token", "password")) {
                if (edit.value(field) != null) {
                    changes.add(AreaSupport.changeNamed(field, field, null, edit.secretFrom(field)));
                }
            }
            return SettingPlan.of("note", changes).leading("Changes the note.");
        }

        // 묻지 않는 영역이라도 비밀 칸이 있으면 카드가 선다.
        @Override
        public boolean asks(String person, SettingEdit edit) {
            return false;
        }

        @Override
        public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
            Map<String, String> got = new HashMap<>();
            secrets.names().forEach(n -> got.put(n, secrets.get(n)));
            written.add(got);
            return "saved";
        }
    }

    private final Notes notes = new Notes();
    private final PcCalls calls = mock(PcCalls.class);
    private final DeploymentSecrets keys = mock(DeploymentSecrets.class);
    private final SettingAreas areas = new SettingAreas(List.of(notes), new SealedAccounts(keys, calls));
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), audit::add);
    private final WorkflowControl control = new WorkflowControl("workflow-1", events::add);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void setUp() {
        when(keys.get(anyString())).thenReturn(AgeIdentityTest.KEY);
        when(calls.recentOutputs("conv-1", "root")).thenReturn(List.of(output("c-1", ONE_LINE), output("c-2", NO_VALUE),
                output("c-3", TWO_LINES), output("c-4", AgeIdentityTest.SEALED)));
        logs.start();
        ((Logger) LoggerFactory.getLogger("com.daquv.quviagent")).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger("com.daquv.quviagent")).detachAppender(logs);
    }

    private static PcCalls.Output output(String call, String text) {
        return new PcCalls.Output(call, "box-1", "seal " + call, text + "\n0123\n");
    }

    private String call(String conversation, String person, String op, Map<String, Object> values) {
        return new EditAreasTool(SettingBundle.SETTINGS, areas, person, relay.gate(person, conversation, McpClient.none()))
                .execute(control, "call-1", "EditSettings", Map.of("area", "sealed-notes", "op", op, "values", values));
    }

    private CompletableFuture<String> start(Map<String, Object> values) {
        return InEnglish.async(() -> call("conv-1", "root", "set", values));
    }

    private static Map<String, Object> sealed(String id) {
        return Map.of("sealed", id);
    }

    private Entry.Confirmation awaitCard() throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no confirmation card was put up");
    }

    @Test
    void oneApprovalPutsTheServersValueInTheFieldAndNothingElseHoldsIt() throws Exception {
        CompletableFuture<String> running = start(Map.of("token", sealed(ONE_LINE_ID)));
        Entry.Confirmation card = awaitCard();

        assertThat(card.secretFields()).isEmpty();
        assertThat(card.summary()).anySatisfy(line -> assertThat(line).contains("Long-lived token", "15 characters", "box-1", "seal c-1"));
        assertThat(card.changes()).singleElement().satisfies(c -> assertThat(c.to()).isEqualTo("what was read on box-1"));
        assertThat(notes.written).isEmpty();

        assertThat(relay.decide(card.id(), Decision.APPROVE, "root").accepted()).isTrue();
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(notes.written).containsExactly(Map.of("token", VALUE));
        assertThat(JsonMappers.DEFAULT.readTree(result).path("success").asBoolean()).isTrue();
        assertThat(audit).isNotEmpty();
        assertThat(logs.list).anyMatch(l -> l.getFormattedMessage().contains("call=c-1"));
        assertThat(result + events + audit + logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList())
                .doesNotContain("zz-fake");
    }

    @Test
    void aRejectedCardWritesNothing() throws Exception {
        CompletableFuture<String> running = start(Map.of("token", sealed(ONE_LINE_ID)));

        relay.decide(awaitCard().id(), Decision.REJECT, "root");

        assertThat(running.get(10, TimeUnit.SECONDS)).contains("CONFIRMATION_REJECTED").doesNotContain("zz-fake");
        assertThat(notes.written).isEmpty();
    }

    @Test
    void anotherFieldOfTheSameCardIsStillTyped() throws Exception {
        CompletableFuture<String> running = start(Map.of("token", sealed(TWO_LINES_ID), "password", SettingEdit.SECRET_MARKER));
        Entry.Confirmation card = awaitCard();
        assertThat(card.secretFields()).containsExactly("password");

        assertThat(relay.decide(card.id(), Decision.APPROVE, "root", CardSecrets.NONE).accepted()).isFalse();
        relay.decide(card.id(), Decision.APPROVE, "root", new CardSecrets(new HashMap<>(Map.of("password", "typed"))));
        running.get(10, TimeUnit.SECONDS);

        assertThat(notes.written).containsExactly(Map.of("token", "line-1\nline-2\n", "password", "typed"));
    }

    @Test
    void aTextOlderThanTheHourWhenTheCardIsPressedWritesNothing() throws Exception {
        CompletableFuture<String> running = start(Map.of("token", sealed(ONE_LINE_ID)));
        Entry.Confirmation card = awaitCard();
        when(calls.recentOutputs("conv-1", "root")).thenReturn(List.of());

        relay.decide(card.id(), Decision.APPROVE, "root");

        assertThat(running.get(10, TimeUnit.SECONDS)).contains("INVALID_ARGUMENT");
        assertThat(notes.written).isEmpty();
    }

    @Test
    void whatIsNotThisPersonsTextForThisFieldPutsUpNoCard() {
        List<String> refused = List.of(
                call("conv-1", "root", "set", Map.of("password", sealed(ONE_LINE_ID))),
                call("conv-1", "root", "set", Map.of("token", sealed(AgeIdentityTest.SEALED_ID))),
                call("conv-1", "root", "set", Map.of("token", sealed(NO_VALUE_ID))),
                call("conv-1", "root", "set", Map.of("token", sealed("0".repeat(20)))),
                call("conv-1", "root", "set", Map.of("token", sealed("a value sent in place of an id"))),
                call("conv-1", "root", "set", Map.of("title", sealed(ONE_LINE_ID))),
                call("conv-1", "root", "test", Map.of("token", sealed(ONE_LINE_ID))),
                call("conv-2", "root", "set", Map.of("token", sealed(ONE_LINE_ID))),
                call("conv-1", "someone-else", "set", Map.of("token", sealed(ONE_LINE_ID))));

        assertThat(refused).allSatisfy(r -> assertThat(r).contains("INVALID_ARGUMENT").doesNotContain("zz-fake", "a value sent"));
        assertThat(events).noneMatch(e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation);
        assertThat(notes.written).isEmpty();
    }

    @Test
    void theAreasReadGivesTheCommandWithThisServersPublicKey() {
        String read = new GetAreasTool(SettingBundle.SETTINGS, areas, "root").execute(control, "call-1", "ReadSettings",
                Map.of("area", "sealed-notes"));

        assertThat(read).contains("secretFromAServer", "echo 'sealed-notes/FIELD'", "age -a -r " + AgeIdentityTest.RECIPIENT);
    }
}
