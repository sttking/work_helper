package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.words.Words;

/**
 * invariant — every attached MCP server reaches a conversation the same way. A tool or Skill only one server offers
 * keeps its own name, so one attached server leaves every name as it was; a name two servers offer is
 * {@code <server>__<name>} for each, as is a tool whose server declares that it stands under the server's name, and a call
 * goes to the server that offered it under the server's own name. Everything else a server declares of a tool reaches the
 * turn unchanged, and the screen a tool names is read from the server that named it. A server
 * that cannot give its tool list takes only its own tools away (or stands on the list it gave last) and is named as the
 * failure; the others' tools stay. Each server's instructions reach the turn — as the server wrote them when it is the
 * only one that wrote any, under the server's name when several did. A server the person has not consented to is left out
 * of the turn and named to the model and the person; only when none is consented to does the consent link end it. A server
 * only a PC can reach is left out while the PC cannot, named to the model with the reason, and to the person unless the
 * reason is the conversation's switch being off.
 *
 * Rule: AGH-I29
 */
class McpServerSetTest {

    @Test
    void oneAttachedServerIsMetAsItIs() {
        FakeServer only = new FakeServer("AskData");
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", only)), null);

        assertThat(set.listTools()).extracting(McpToolSpec::name).containsExactly("AskData");
        assertThat(set.toolServers()).isEmpty();
        assertThat(set.sourceOf("AskData")).isNull();
        only.down = true;
        assertThatThrownBy(set::listTools).isInstanceOf(McpClientException.class);
        assertThat(McpServerSet.of(List.of(), null).listTools()).isEmpty();
    }

    @Test
    void aNameTwoServersOfferIsPrefixedForBoth_andACallReachesTheServerThatOfferedIt() {
        FakeServer data = new FakeServer("AskData", "Search");
        FakeServer tickets = new FakeServer("OpenTicket", "Search");
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", data),
                new McpServerSet.Member("tickets", "tickets.example", tickets)), null);

        assertThat(set.listTools()).extracting(McpToolSpec::name)
                .containsExactly("AskData", "quvi-data__Search", "OpenTicket", "tickets__Search");

        set.call("tickets__Search", Map.of("q", "x"), null);
        set.call("AskData", Map.of(), null);
        assertThat(tickets.called).containsExactly("Search");
        assertThat(data.called).containsExactly("AskData");
        assertThatThrownBy(() -> set.call("Nope", Map.of(), null)).isInstanceOf(McpClientException.class)
                .matches(e -> ((McpClientException) e).isUnknownTool());
    }

    @Test
    void onlyTheNameOfAToolChanges_andItsScreenIsReadFromItsServer() {
        Map<String, Object> input = Map.of("type", "object", "properties", Map.of("send", Map.of("type", "boolean")));
        Map<String, Object> output = Map.of("type", "object", "properties", Map.of("rows", Map.of("type", "array")));
        McpToolSpec search = new McpToolSpec("Search", "finds", input, List.of("model", "app"), false, output,
                "ui://tickets/search", "a-role", false, false, true, new McpToolSpec.Preview("send", List.of("rows")));
        McpToolSpec open = search.named("OpenTicket");
        FakeServer data = new FakeServer("Search");
        FakeServer tickets = new FakeServer();
        tickets.declared = List.of(search, open);
        McpServerSet.Member member = new McpServerSet.Member("tickets", "tickets.example", tickets);

        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", data), member), null);
        assertThat(set.listTools()).contains(search.named("tickets__Search"), open);
        set.readResource("ui://tickets/search");
        assertThat(tickets.read).containsExactly("ui://tickets/search");
        assertThat(data.read).isEmpty();

        assertThat(McpServerSet.of(List.of(McpServerSet.Member.viaPc("tickets", "tickets.example", tickets)), null)
                .listTools()).containsExactly(search, open);
    }

    @Test
    void aToolItsServerDeclaresUnderItsNameStandsThereAlone_andBesideOthers() {
        FakeServer other = new FakeServer("EditPeople");
        other.underServerName = true;
        McpServerSet.Member member = new McpServerSet.Member("other-quring", "other.example", other);

        for (McpClient set : List.of(McpServerSet.of(List.of(member), null),
                McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", new FakeServer("AskData")),
                        member), null))) {
            assertThat(set.listTools()).extracting(McpToolSpec::name).contains("other-quring__EditPeople")
                    .doesNotContain("EditPeople");
            assertThat(set.ownToolName("other-quring__EditPeople")).isEqualTo("EditPeople");
            assertThat(set.sourceOf("other-quring__EditPeople"))
                    .isEqualTo(new McpClient.ToolSource("other-quring", "other.example"));
            set.call("other-quring__EditPeople", Map.of(), null);
        }
        assertThat(other.called).containsExactly("EditPeople", "EditPeople");
    }

    @Test
    void aBareNameNeverReachesAToolDeclaredUnderItsServersName() {
        FakeServer other = new FakeServer("EditPeople");
        other.underServerName = true;
        McpClient set = McpServerSet.of(List.of(
                new McpServerSet.Member("quvi-data", "data.example", new FakeServer("AskData")),
                new McpServerSet.Member("other-quring", "other.example", other)), null);

        assertThatThrownBy(() -> set.call("EditPeople", Map.of(), null)).isInstanceOf(McpClientException.class);
        assertThat(other.called).isEmpty();
    }

    @Test
    void aServerThatCannotListTakesOnlyItsOwnToolsAway_andStandsOnItsLastList() {
        FakeServer data = new FakeServer("AskData");
        FakeServer tickets = new FakeServer("OpenTicket");
        McpServerSet.LastLists last = new McpServerSet.LastLists();
        List<McpServerSet.Member> members = List.of(new McpServerSet.Member("quvi-data", "data.example", data),
                new McpServerSet.Member("tickets", "tickets.example", tickets));

        tickets.down = true;
        McpClient firstTurn = McpServerSet.of(members, last);
        assertThat(firstTurn.listTools()).extracting(McpToolSpec::name).containsExactly("AskData");
        assertThat(firstTurn.listFailures()).extracting(McpListFailure::server).containsExactly("tickets.example");

        tickets.down = false;
        McpServerSet.of(members, last).listTools();
        tickets.down = true;
        McpClient laterTurn = McpServerSet.of(members, last);
        assertThat(laterTurn.listTools()).extracting(McpToolSpec::name).containsExactly("AskData", "OpenTicket");
        assertThat(laterTurn.listFailures()).hasSize(1);
    }

    @Test
    void eachServersInstructionsReachTheTurn() {
        FakeServer data = new FakeServer("AskData");
        FakeServer tickets = new FakeServer("OpenTicket");
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", data),
                new McpServerSet.Member("tickets", "tickets.example", tickets)), null);

        data.instructions = "Ask data with AskData.";
        assertThat(set.readContext().instructions()).isEqualTo("Ask data with AskData.");

        tickets.instructions = "File tickets.";
        assertThat(set.readContext().instructions())
                .isEqualTo("### quvi-data\n\nAsk data with AskData.\n\n### tickets\n\nFile tickets.");
    }

    @Test
    void eachToolKnowsItsServer_andEachServersInstructionsStayItsOwn() {
        FakeServer data = new FakeServer("AskData", "Search");
        FakeServer tickets = new FakeServer("OpenTicket", "Search");
        data.instructions = "Answers questions about data. More.";
        tickets.instructions = "Opens tickets.";
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", data),
                new McpServerSet.Member("tickets", "tickets.example", tickets)), null);

        set.listTools();

        assertThat(set.toolServers()).containsEntry("AskData", "quvi-data").containsEntry("quvi-data__Search", "quvi-data")
                .containsEntry("OpenTicket", "tickets").containsEntry("tickets__Search", "tickets");
        assertThat(set.readContext().servers()).containsExactly(
                new McpContext.ServerInstructions("quvi-data", "Answers questions about data. More."),
                new McpContext.ServerInstructions("tickets", "Opens tickets."));
    }

    @Test
    void aServerTheMemberHasNotConsentedToTakesOnlyItsOwnToolsAway_andIsNamedToTheTurn() {
        FakeServer data = new FakeServer("AskData");
        FakeServer tickets = new FakeServer("OpenTicket");
        data.instructions = "Ask data with AskData.";
        tickets.consent = true;
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", data),
                new McpServerSet.Member("tickets", "tickets.example", tickets)), null);

        assertThat(set.listTools()).extracting(McpToolSpec::name).containsExactly("AskData");
        assertThat(set.listFailures()).isEmpty();
        assertThat(set.consentPending()).extracting(McpConsentRequired::server, McpConsentRequired::authorizeUrl)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("tickets", "https://quring.example/consent"));
        assertThat(set.readContext().instructions()).isEqualTo("Ask data with AskData.");
        assertThat(set.readContext().servers()).extracting(McpContext.ServerInstructions::name)
                .containsExactly("quvi-data");
        assertThat(set.listPrompts()).isEmpty();
    }

    @Test
    void aServerThatLaterConsentsComesBack_andNoOneIsPendingAnyMore() {
        FakeServer data = new FakeServer("AskData");
        FakeServer tickets = new FakeServer("OpenTicket");
        tickets.consent = true;
        List<McpServerSet.Member> members = List.of(new McpServerSet.Member("quvi-data", "data.example", data),
                new McpServerSet.Member("tickets", "tickets.example", tickets));
        McpServerSet.of(members, null).listTools();

        tickets.consent = false;
        McpClient set = McpServerSet.of(members, null);
        assertThat(set.listTools()).extracting(McpToolSpec::name).containsExactly("AskData", "OpenTicket");
        assertThat(set.consentPending()).isEmpty();
    }

    @Test
    void whenNoAttachedServerIsConsentedTo_theListingEndsWithTheConsentLink() {
        FakeServer data = new FakeServer("AskData");
        FakeServer tickets = new FakeServer("OpenTicket");
        data.consent = true;
        tickets.consent = true;
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", data),
                new McpServerSet.Member("tickets", "tickets.example", tickets)), null);

        assertThatThrownBy(set::listTools).isInstanceOf(McpConsentRequired.class);
        assertThatThrownBy(set::readContext).isInstanceOf(McpConsentRequired.class);
        assertThatThrownBy(set::listPrompts).isInstanceOf(McpConsentRequired.class);
    }

    @Test
    void whenNoneOfSeveralIsConsentedTo_theAnswerCarriesALinkForEachUnderItsRegisteredName() {
        FakeServer data = new FakeServer("AskData");
        FakeServer tickets = new FakeServer("OpenTicket");
        data.consent = true;
        tickets.consent = true;
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", data),
                new McpServerSet.Member("helpdesk", "tickets.example", tickets)), null);

        for (ThrowingCallable read : List.<ThrowingCallable>of(set::listTools, set::readContext, set::listPrompts)) {
            assertThatThrownBy(read).isInstanceOf(McpConsentRequired.class).hasMessage(
                    "MCP 도구 'quvi-data' 사용에는 계정 연결이 필요합니다. 다음 링크에서 인증하세요: https://quring.example/consent\n\n"
                    + "MCP 도구 'helpdesk' 사용에는 계정 연결이 필요합니다. 다음 링크에서 인증하세요: https://quring.example/consent");
        }
    }

    @Test
    void whyAServerIsNotReachedIsSaidInTheTurnsLanguage_whenSeveralAreReadAtOnce() {
        FakeServer lan = new FakeServer("Lan");
        lan.away = PcRouteUnavailable.Reason.NOT_LINKED;
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("quvi-data", "data.example", new FakeServer("AskData")),
                new McpServerSet.Member("lan", "lan.example", lan, true)), null);

        for (String language : Words.LANGUAGES) {
            try (Words.Scope spoken = Words.speak(language)) {
                set.listTools();
            }
            assertThat(set.pcUnreached()).singleElement()
                    .satisfies(u -> assertThat(u.why()).hasMessage(Words.in(language, "pcRoute.notLinked")));
        }
    }

    @Test
    void aServerThePcCannotReachNowIsLeftOutAndNamed_evenWhenItIsTheOnlyOne() {
        FakeServer data = new FakeServer("AskData");
        FakeServer lan = new FakeServer("OpenTicket");
        McpServerSet.LastLists last = new McpServerSet.LastLists();
        List<McpServerSet.Member> members = List.of(new McpServerSet.Member("quvi-data", "data.example", data),
                McpServerSet.Member.viaPc("tickets", "tickets.corp", lan));
        McpServerSet.of(members, last).listTools();

        lan.away = PcRouteUnavailable.Reason.SWITCH_OFF;
        McpClient off = McpServerSet.of(members, last);
        assertThat(off.listTools()).extracting(McpToolSpec::name).as("not even its last list").containsExactly("AskData");
        assertThat(off.listFailures()).isEmpty();
        assertThat(off.pcUnreached()).singleElement().satisfies(u -> {
            assertThat(u.server()).isEqualTo("tickets");
            assertThat(u.tellsPerson()).as("the switch is the person's own choice").isFalse();
        });
        assertThat(McpPcUnreached.forModel(off.pcUnreached())).contains("- tickets: ", "is off");

        lan.away = PcRouteUnavailable.Reason.NOT_LINKED;
        McpClient alone = McpServerSet.of(members.subList(1, 2), last);
        assertThat(alone.listTools()).isEmpty();
        assertThat(alone.readContext().instructions()).isEmpty();
        assertThat(alone.pcUnreached()).singleElement().matches(McpPcUnreached::tellsPerson);
        assertThat(McpPcUnreached.forModel(List.of())).isEmpty();
    }

    @Test
    void whereTheDecodingRulesAreReadKeepsTheServerThatOfferedThem() {
        FakeServer tickets = new FakeServer("OpenTicket");
        FakeServer data = new FakeServer("AskData");
        data.rules = new McpContext.DecodingRulesLink(null, "rules://all");
        McpClient set = McpServerSet.of(List.of(new McpServerSet.Member("tickets", "tickets.example", tickets),
                new McpServerSet.Member("quvi-data", "data.example", data)), null);

        McpContext.DecodingRulesLink link = set.readContext().decodingRules();

        assertThat(link).isEqualTo(new McpContext.DecodingRulesLink("quvi-data", "rules://all"));
        assertThat(set.readResource(link.server(), link.uri()).fileName()).isEqualTo("read by [AskData]");
    }

    private static final class FakeServer implements McpClient {

        private final List<String> tools;
        final List<String> called = new ArrayList<>();
        final List<String> read = new ArrayList<>();
        List<McpToolSpec> declared;
        boolean down;
        boolean consent;
        boolean underServerName;
        PcRouteUnavailable.Reason away;
        String instructions = "";
        McpContext.DecodingRulesLink rules;

        FakeServer(String... tools) {
            this.tools = List.of(tools);
        }

        @Override
        public List<McpToolSpec> listTools() {
            if (away != null) {
                throw new PcRouteUnavailable(away);
            }
            if (consent) {
                throw new McpConsentRequired("tickets", "https://quring.example/consent");
            }
            if (down) {
                throw new McpClientException("tools/list refused").withHttpStatus(503);
            }
            if (declared != null) {
                return declared;
            }
            return tools.stream().map(t -> new McpToolSpec(t, t, Map.of(), null, null, null, null, null, null,
                    underServerName)).toList();
        }

        @Override
        public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
            called.add(toolName);
            return new McpCallResult.Done(toolName, null, List.of());
        }

        @Override
        public Resource readResource(String uri) {
            read.add(uri);
            return new Resource(new byte[0], "application/json", "read by " + tools);
        }

        @Override
        public List<McpPrompt> listPrompts() {
            if (consent) {
                throw new McpConsentRequired("tickets", "https://quring.example/consent");
            }
            return List.of();
        }

        @Override
        public McpContext readContext() {
            if (away != null) {
                throw new PcRouteUnavailable(away);
            }
            if (consent) {
                throw new McpConsentRequired("tickets", "https://quring.example/consent");
            }
            return new McpContext(instructions, List.of(), 0, rules);
        }
    }
}
