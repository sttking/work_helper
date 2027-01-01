package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — the reach file is the deployment's access system's, in q-play's format ({@code {generated_at, people: {email:
 * [row…]}}}), and {@code GET /native/hosts} hands the shell the person's rows as written, under the shell's field names. A
 * file in the exact shape the access system renders reads; a malformed row is left out, and a file that is not the format
 * stops the start and, after it, reads as nothing.
 *
 * Rule: RD-I25, RD-C7
 */
class ReachFileFormatTest {

    private static final String ME = "me@example.com";
    // What the shell's SshReachRow declares (quvi-desktop contracts/src/ssh.ts).
    private static final Set<String> SHELL_ROW_FIELDS =
            Set.of("host", "address", "port", "user", "route", "tier", "jump", "targets", "agent_user");

    private final ObjectMapper mapper = new ObjectMapper();

    @TempDir
    Path tmp;

    private static final String REACH = """
            {"generated_at": "2026-11-06T00:00:00Z", "people": {
              "Me@Example.com": [
                {"host": "box-a", "address": "10.0.0.26", "port": 22, "user": "ops", "route": "vpn", "tier": 2, "app_key": true},
                {"host": "box-b", "address": "10.0.0.3", "port": 22, "user": "ops", "route": "vpn", "tier": 1, "app_key": false},
                {"host": "acme", "address": "192.0.2.20", "port": 22, "user": null, "route": "jump",
                 "jump": {"host": "jump", "address": "203.0.113.10", "port": 22, "user": "jump"}, "app_key": true},
                {"host": "beta", "address": "10.0.0.5", "port": 22, "user": null, "route": "customer_vpn"},
                {"host": "broken", "address": "10.0.0.1; rm -rf /", "port": 22, "user": null, "route": "customer_vpn"},
                {"host": "nojump", "address": "10.0.0.9", "port": 22, "user": null, "route": "jump"}
              ],
              "other@example.com": [
                {"host": "acme", "address": "192.0.2.20", "port": 22, "user": null, "route": "jump",
                 "jump": {"host": "jump", "address": "203.0.113.10", "port": 22, "user": "jump"}}
              ]
            }}
            """;

    @Test
    void theHostsAnswerIsThePersonsRowsAsWritten_leavingAMalformedRowOut() throws Exception {
        ReachFileReader r = reader(REACH);
        ReachFileReader.HostsAnswer mine = r.forPerson(ME);

        assertThat(mine.available()).isTrue();
        assertThat(mine.generatedAt()).isEqualTo("2026-11-06T00:00:00Z");
        assertThat(mine.hosts()).extracting(ReachFileReader.ReachRow::host).containsExactly("box-a", "box-b", "acme", "beta");
        assertThat(mine.hosts().get(1).tier()).isEqualTo(1);
        JsonNode body = json(mine);
        assertThat(body.get("hosts").get(2).get("jump"))
                .isEqualTo(mapper.readTree("{\"host\":\"jump\",\"address\":\"203.0.113.10\",\"port\":22,\"user\":\"jump\"}"));
        assertThat(body.toString()).doesNotContain("app_key").doesNotContain("other@");
        assertThat(json(r.forPerson("nobody@example.com")))
                .isEqualTo(mapper.readTree("{\"available\":true,\"generatedAt\":\"2026-11-06T00:00:00Z\",\"hosts\":[]}"));
    }

    @Test
    void aJumpRowKeepsItsRowWithoutTheJumpVmsName_butNotWithAMalformedOne() throws Exception {
        ReachFileReader r = reader("""
                {"generated_at": "x", "people": {"me@example.com": [
                  {"host": "acme", "address": "192.0.2.20", "port": 22, "user": null, "route": "jump",
                   "jump": {"address": "203.0.113.10", "port": 22, "user": "jump"}},
                  {"host": "bad", "address": "10.0.0.7", "port": 22, "user": null, "route": "jump",
                   "jump": {"host": "jump; rm", "address": "203.0.113.10", "port": 22, "user": "jump"}}
                ]}}
                """);
        assertThat(json(r.forPerson(ME).hosts())).isEqualTo(mapper.readTree("""
                [{"host": "acme", "address": "192.0.2.20", "port": 22, "user": null, "route": "jump", "tier": null,
                  "jump": {"address": "203.0.113.10", "port": 22, "user": "jump"}}]
                """));
    }

    @Test
    void aJumpRowKeepsItsOpenedAddressesAsWritten_andAMalformedListLeavesTheRowOut() throws Exception {
        ReachFileReader r = reader("""
                {"generated_at": "x", "people": {"me@example.com": [
                  {"host": "acme", "address": "192.0.2.20", "port": 22, "user": null, "route": "jump",
                   "jump": {"host": "jump", "address": "203.0.113.10", "port": 22, "user": "jump"},
                   "targets": [{"address": "192.0.2.20", "port": 22}, {"address": "192.0.2.21", "port": 22, "name": " DB "},
                               {"address": "192.0.2.22", "port": 2222, "name": "two\\nlines"}]},
                  {"host": "bad", "address": "10.0.0.7", "port": 22, "user": null, "route": "jump",
                   "jump": {"host": "jump", "address": "203.0.113.10", "port": 22, "user": "jump"},
                   "targets": [{"address": "10.0.0.7; rm", "port": 22}]},
                  {"host": "none-open", "address": "10.0.0.8", "port": 22, "user": null, "route": "jump",
                   "jump": {"host": "jump", "address": "203.0.113.10", "port": 22, "user": "jump"}, "targets": []},
                  {"host": "not-a-list", "address": "10.0.0.9", "port": 22, "user": null, "route": "jump",
                   "jump": {"host": "jump", "address": "203.0.113.10", "port": 22, "user": "jump"}, "targets": {}}
                ]}}
                """);
        JsonNode hosts = json(r.forPerson(ME).hosts());
        assertThat(hosts).hasSize(2);
        assertThat(hosts.get(0).get("targets")).isEqualTo(mapper.readTree("""
                [{"address": "192.0.2.20", "port": 22}, {"address": "192.0.2.21", "port": 22, "name": "DB"},
                 {"address": "192.0.2.22", "port": 2222}]
                """));
        assertThat(hosts.get(1).get("host").asText()).isEqualTo("none-open");
        assertThat(hosts.get(1).get("targets")).isEqualTo(mapper.readTree("[]"));
    }

    @Test
    void everyFieldARowHasMustBeWellFormed_orTheRowIsLeftOut() {
        ReachFileReader r = reader("""
                {"people": {"me@example.com": [
                  {"host": "ok", "address": "10.0.0.1", "port": 22, "user": "ops", "route": "vpn", "tier": 3, "agent_user": "agent"},
                  {"host": "no-port", "address": "10.0.0.2", "user": "ops", "route": "vpn", "tier": 2},
                  {"host": "port-0", "address": "10.0.0.3", "port": 0, "user": "ops", "route": "vpn", "tier": 2},
                  {"host": "port-text", "address": "10.0.0.4", "port": "22", "user": "ops", "route": "vpn", "tier": 2},
                  {"host": "user-number", "address": "10.0.0.5", "port": 22, "user": 7, "route": "vpn", "tier": 2},
                  {"host": "user-shell", "address": "10.0.0.6", "port": 22, "user": "ops$(id)", "route": "vpn", "tier": 2},
                  {"host": "route-other", "address": "10.0.0.7", "port": 22, "user": "ops", "route": "ssh", "tier": 2},
                  {"host": "agent-bad", "address": "10.0.0.8", "port": 22, "user": "ops", "route": "vpn", "agent_user": "a b"},
                  {"host": "jump-not-object", "address": "10.0.0.9", "port": 22, "user": null, "route": "customer_vpn", "jump": "x"},
                  {"host": "no-tier", "address": "10.0.0.10", "port": 22.0, "route": "vpn", "tier": 1.5},
                  "not an object"
                ]}}
                """);
        List<ReachFileReader.ReachRow> rows = r.forPerson(ME).hosts();
        assertThat(rows).extracting(ReachFileReader.ReachRow::host).containsExactly("ok", "no-tier");
        assertThat(rows.get(0).agentUser()).isEqualTo("agent");
        assertThat(json(rows.get(0)).has("agent_user")).isTrue();
        assertThat(rows.get(1).user()).isNull();
        assertThat(rows.get(1).port()).isEqualTo(22);
        assertThat(rows.get(1).tier()).as("a tier that is not a whole number is no tier").isNull();
        assertThat(r.read().generatedAt()).isNull();
    }

    @Test
    void anEmailKeyIsTrimmedAndLowerCased_andAKeyThatIsNoAddressIsLeftOut() {
        ReachFileReader r = reader("""
                {"generated_at": "x", "people": {
                  " Me@Example.COM ": [{"host": "a", "address": "10.0.0.1", "port": 22, "user": "ops", "route": "vpn", "tier": 2}],
                  "me@example.com": [{"host": "b", "address": "10.0.0.2", "port": 22, "user": "ops", "route": "vpn", "tier": 2}],
                  "not-an-address": [{"host": "c", "address": "10.0.0.3", "port": 22, "user": "ops", "route": "vpn", "tier": 2}],
                  "two words@example.com": [{"host": "d", "address": "10.0.0.4", "port": 22, "user": "ops", "route": "vpn", "tier": 2}],
                  "rows@example.com": {"host": "e"}
                }}
                """);
        assertThat(r.forPerson("ME@example.com ").hosts()).extracting(ReachFileReader.ReachRow::host).containsExactly("a", "b");
        assertThat(r.read().byUser()).containsOnlyKeys(ME);
    }

    @Test
    void aFileThatIsNotTheFormatStopsTheStart_andAfterItReadsAsNothing() throws Exception {
        // The draft's `users` key and camel-case `generatedAt` are not the format.
        for (String content : List.of("{\"not\":\"it\"}", "not json", "[]",
                "{\"generatedAt\": \"x\", \"users\": {\"me@example.com\": []}}", "{\"people\": []}")) {
            Path file = tmp.resolve("ssh-reach.json");
            Files.writeString(file, content);
            ReachFileReader r = new ReachFileReader(new RemoteDirSettings(file.toString(), "", "", List.of()), mapper);
            assertThatThrownBy(r::validateOnStart).as(content).isInstanceOf(IllegalStateException.class)
                    .hasNoCause().message().doesNotContain(content);
            assertThat(json(r.forPerson(ME)))
                    .isEqualTo(mapper.readTree("{\"available\":false,\"generatedAt\":null,\"hosts\":[]}"));
            assertThat(r.read().jumpRowOf("acme")).isNull();
        }
        ReachFileReader none = new ReachFileReader(
                new RemoteDirSettings(tmp.resolve("absent.json").toString(), "", "", List.of()), mapper);
        none.validateOnStart();
        assertThat(none.forPerson(ME).available()).as("a deployment without the file has no rows, and reads").isTrue();
    }

    @Test
    void aFileInTheShapeTheAccessSystemRendersReads_andTheShellGetsItsFieldsAsWritten() throws Exception {
        String rendered;
        try (InputStream in = getClass().getResourceAsStream("/remotedir/ssh-reach.control-plane.json")) {
            rendered = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        ReachFileReader r = reader(rendered);
        r.validateOnStart();

        ReachFileReader.HostsAnswer alice = r.forPerson("alice@example.com");
        assertThat(alice.available()).isTrue();
        assertThat(alice.generatedAt()).isEqualTo("2026-12-01T00:00:00Z");
        assertThat(alice.hosts()).extracting(ReachFileReader.ReachRow::host).containsExactly("build-box", "ops-box", "acme", "beta");
        assertThat(alice.hosts().get(0).isInternalBox()).isTrue();
        assertThat(alice.hosts().get(2).isInternalBox()).isFalse();
        assertThat(r.forPerson("bob@example.com").hosts()).extracting(ReachFileReader.ReachRow::user)
                .containsExactly("bob", "ops", null);
        assertThat(r.read().jumpRowOf("acme").targets()).hasSize(3);

        // The access system's host keys are not part of the row q-play passes on.
        JsonNode body = json(alice);
        assertThat(body).isEqualTo(mapper.readTree("""
                {"available": true, "generatedAt": "2026-12-01T00:00:00Z", "hosts": [
                  {"host": "build-box", "address": "10.0.0.26", "port": 22, "user": "ops", "route": "vpn", "tier": 2},
                  {"host": "ops-box", "address": "10.0.0.3", "port": 22, "user": "ops", "route": "vpn", "tier": 1},
                  {"host": "acme", "address": "192.0.2.20", "port": 22, "user": null, "route": "jump", "tier": null,
                   "jump": {"host": "jump", "address": "203.0.113.10", "port": 22, "user": "jump"},
                   "targets": [{"address": "192.0.2.20", "port": 22}, {"address": "192.0.2.20", "port": 2222},
                               {"address": "192.0.2.21", "port": 22, "name": "DB"}]},
                  {"host": "beta", "address": "198.51.100.5", "port": 22, "user": null, "route": "jump", "tier": null,
                   "jump": {"host": "jump", "address": "203.0.113.10", "port": 22, "user": "jump"},
                   "targets": [{"address": "198.51.100.5", "port": 22}]}
                ]}
                """));
        for (JsonNode row : body.get("hosts")) {
            assertThat(fieldNames(row)).isSubsetOf(SHELL_ROW_FIELDS);
        }
    }

    private ReachFileReader reader(String content) {
        try {
            Path file = tmp.resolve("ssh-reach.json");
            Files.writeString(file, content);
            return new ReachFileReader(new RemoteDirSettings(file.toString(), "", "", List.of()), mapper);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode json(Object value) {
        return mapper.valueToTree(value);
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> out = new HashSet<>();
        node.fieldNames().forEachRemaining(out::add);
        return out;
    }
}
