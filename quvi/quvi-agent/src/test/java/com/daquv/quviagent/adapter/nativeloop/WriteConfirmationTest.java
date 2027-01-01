package com.daquv.quviagent.adapter.nativeloop;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.StopCause;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.PcRoute;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.CardScreens;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.support.JsonMappers;

/**
 * boundary — quvi-data 가 쓰기를 사람에게 묻는 길(가짜 quvi, 실제 HTTP): 확인이 스트림에 올라 도구 호출을 보류하고,
 * 소유자의 결정만 한 번 받아 쓰기를 실행하거나 막는다. 서버가 한 동작과 기본값인 거절로 묻는 틀도 승인·거절로 묻고, 승인은 그 동작과
 * 서버가 채워 둔 나머지 칸을 보낸다. 동작이 둘 이상인 틀은 사람에게 묻지 않고 쓰지 않는다. choice 밖의 칸을 꼭 채우라는 틀은 그 칸을 카드에
 * 세워 사람이 채우고, 틀에 맞는 값만 승인과 함께 간다 — 카드가 그리지 못하는 칸이 있으면 묻지 않는다. 서버가 물음과 함께 낸 화면은
 * 카드가 기다리는 동안만 서고, 그 화면이 없어도 물음은 그대로 묻는다.
 *
 * Rule: QAP-I7
 */
class WriteConfirmationTest {

    private static final Instant START = Instant.parse("2026-12-14T00:00:00Z");
    private static final String OWNER = "owner-1";

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;
    private TestClock clock;
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup", "write_rows", "big");
        clock = new TestClock(START);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private Relay relay(int maxResultChars) {
        return new Relay(new RelaySettings(maxResultChars, Duration.ofMinutes(30), Duration.ofHours(1),
                Duration.ofMillis(20)), clock, audit::add);
    }

    private Relay open(ScriptedLlm llm, Relay relay, String owner) {
        return open(llm, relay, owner, mcp.address());
    }

    private Relay open(ScriptedLlm llm, Relay relay, String owner, URI server) {
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay).open(new OpenRequest("conv-1",
                Optional.empty(), TurnSetup.NONE, Workspace.none(),
                new McpEntry("b-data", server, () -> "human-token", null), CredentialSource.none(), SandboxTier.TIER_0, owner));
        log = new EventLog();
        session.events().subscribe(log);
        return relay;
    }

    private static ScriptedLlm llm() {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
    }

    private ScriptedLlm writeThenAnswer(String modelText) {
        return llm()
                .thenLoad("write_rows")
                .then(req -> LlmResponse.ofToolCalls(
                        List.of(ScriptedLlm.call("w1", "write_rows", Map.of("table", "orders"))), modelText, "raw"))
                .then(req -> LlmResponse.ofText("result: " + ScriptedLlm.lastToolResult(req), "raw"));
    }

    private Entry.Confirmation waiting() throws InterruptedException {
        return (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) log.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation)).entry();
    }

    private List<String> confirmationStates() {
        return log.events.stream().map(e -> e instanceof OrchestratorEvent.EntryStarted s ? s.entry()
                        : e instanceof OrchestratorEvent.EntryCompleted c ? c.entry() : null)
                .filter(Entry.Confirmation.class::isInstance).map(Entry.Confirmation.class::cast)
                .map(Entry.Confirmation::state).toList();
    }

    private OrchestratorEvent.WorkflowCompleted finish() throws InterruptedException {
        return (OrchestratorEvent.WorkflowCompleted) log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }

    private static String sawByModel(ScriptedLlm llm) {
        return ScriptedLlm.lastToolResult(llm.requests.get(llm.requests.size() - 1));
    }

    @Test
    void aWriteWaitsOnTheStreamAndRunsOnlyAfterTheOwnerApproves() throws Exception {
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();

        // 보류: 스트림에 waiting 이 있고 서버는 아직 아무것도 쓰지 않았고 도구 호출은 끝나지 않았다.
        assertThat(confirmation.state()).isEqualTo("waiting");
        assertThat(confirmation.tool()).isEqualTo("write_rows");
        assertThat(confirmation.expiresAt()).isEqualTo(START.plus(Duration.ofMinutes(30)).toEpochMilli());
        assertThat(mcp.writes).isEmpty();
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).extracting(OrchestratorEvent.EntryCompleted::entry)
                .noneMatch(i -> i instanceof Entry.ToolCall t && t.name().equals("write_rows"));

        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER)).isEqualTo(DecisionResult.ACCEPTED);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.writes).containsExactly(Map.of("table", "orders"));
        assertThat(contents()).containsExactly(Map.of("choice", "approve"));
        assertThat(sawByModel(llm)).isEqualTo("wrote 3 rows");
        assertThat(confirmationStates()).containsExactly("waiting", "approved", "done");
        // 서버는 이 클라이언트가 revision 과 form 확인 capability 를 밝힌 요청에만 사람에게 묻는다.
        assertThat(mcp.callMetas).allSatisfy(meta -> {
            assertThat(meta.path("io.modelcontextprotocol/protocolVersion").asText()).isEqualTo("2026-07-28");
            assertThat(meta.path("io.modelcontextprotocol/clientCapabilities").path("elicitation").has("form"))
                    .isTrue();
        });
        assertThat(audit).extracting(AuditEntry::action).containsSubsequence(AuditEntry.Action.TOOL_CALL,
                AuditEntry.Action.CONFIRMATION_REQUESTED, AuditEntry.Action.CONFIRMATION_APPROVED,
                AuditEntry.Action.TOOL_RESULT);
    }

    private static final String CARD_URL = "https://quvi.example.com/quvi-bot/secret-card?card=eyJqIjoiMSJ9.c2ln";

    // 비밀이 걸린 카드: 데이터 서버의 링크를 quring 자신의 페이지로 바꿔 보이고, 아직 정하지 않고 눌렀으면 같은 카드를 다시 세운다.
    @Test
    void aSecretCardOfTheDataServerOpensOnQuringsOwnPageAndEndsAsThePageEnded() throws Exception {
        mcp.askUrl = CARD_URL;
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER, URI.create(mcp.address() + "/data"));

        session.say(new UserInput("change the password"));
        Entry.Confirmation first = waiting();
        assertThat(first.page()).isEqualTo("/quvi-bot/secret-card?card=eyJqIjoiMSJ9.c2ln&server=b-data");
        assertThat(relay.decide(first.id(), Decision.APPROVE, OWNER)).isEqualTo(DecisionResult.ACCEPTED);

        Entry.Confirmation again = (Entry.Confirmation) ((OrchestratorEvent.EntryStarted) log.await(
                e -> e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c
                        && !c.id().equals(first.id()) && "waiting".equals(c.state()))).entry();
        assertThat(again.page()).isEqualTo(first.page());
        mcp.pageOutcome = "Applied by the person on the card page.";
        assertThat(relay.decide(again.id(), Decision.APPROVE, OWNER)).isEqualTo(DecisionResult.ACCEPTED);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(sawByModel(llm)).isEqualTo("Applied by the person on the card page.");
        assertThat(mcp.callMetas).allSatisfy(meta -> assertThat(
                meta.path("io.modelcontextprotocol/clientCapabilities").path("elicitation").has("url")).isTrue());
    }

    @Test
    void closingASecretCardTellsTheServerSoThePageCanNoLongerWrite() throws Exception {
        mcp.askUrl = CARD_URL;
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER, URI.create(mcp.address() + "/data"));

        session.say(new UserInput("change the password"));
        assertThat(relay.decide(waiting().id(), Decision.REJECT, OWNER)).isEqualTo(DecisionResult.ACCEPTED);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.declines).hasSize(1);
        assertThat(sawByModel(llm)).contains("CONFIRMATION_REJECTED").contains("Nothing was written");
    }

    // incident 2026-12-29: stopping the turn closed the card in the conversation but not its page, where a press still wrote.
    @Test
    void stoppingTheTurnTellsTheServerSoThePageOfItsSecretCardCanNoLongerWrite() throws Exception {
        mcp.askUrl = CARD_URL;
        ScriptedLlm llm = writeThenAnswer(null);
        open(llm, relay(100_000), OWNER, URI.create(mcp.address() + "/data"));

        session.say(new UserInput("change the password"));
        waiting();
        session.interrupt();
        assertThat(finish().status()).isEqualTo(WorkflowStatus.INTERRUPTED);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(mcp.declines).hasSize(1));
        assertThat(mcp.writes).isEmpty();
        // The notice is still the same call: the data server's lines for it join quring's by this id.
        assertThat(mcp.callRequestIds).hasSize(2).doesNotContainNull();
        assertThat(mcp.callRequestIds.get(1)).isEqualTo(mcp.callRequestIds.get(0));
    }

    // PC 를 거쳐야 닿는 데이터 서버의 카드는 페이지가 닿지 못한다 — 열 수 없는 카드를 세우지 않게 링크로 물으라고 밝히지 않는다.
    @Test
    void aDataServerReachedThroughAPersonsPcIsNotToldThatQuringCanAskByLink() throws Exception {
        PcRoute route = new PcRoute() {
            @Override
            public String sessionId() {
                return "conv-1";
            }

            @Override
            public void check(URI target) {
            }

            @Override
            public PcRoute as(String person) {
                return this;
            }

            @Override
            public Socket open(URI target) {
                try {
                    return new Socket(target.getHost(), target.getPort());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
        HttpMcpClient client = HttpMcpClient.stateless("b-data", List.of(URI.create(mcp.address() + "/data")), () -> "human-token",
                route);

        client.call("write_rows", Map.of(), null);

        assertThat(mcp.callMetas).isNotEmpty().allSatisfy(meta -> assertThat(
                meta.path("io.modelcontextprotocol/clientCapabilities").path("elicitation").has("url")).isFalse());
    }

    // 데이터 서버가 아닌 서버의 링크는 사람에게 열라고 하지 않는다 — 그런 물음을 받는다고 밝히지도 않는다.
    @Test
    void aLinkOfAnotherServerIsNeverShownAndTheCapabilityIsNotDeclaredToIt() throws Exception {
        mcp.askUrl = CARD_URL;
        ScriptedLlm llm = writeThenAnswer(null);
        open(llm, relay(100_000), OWNER);

        session.say(new UserInput("change the password"));
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(confirmationStates()).isEmpty();
        assertThat(sawByModel(llm)).contains("CONFIRMATION_UNSUPPORTED");
        assertThat(mcp.callMetas).allSatisfy(meta -> assertThat(
                meta.path("io.modelcontextprotocol/clientCapabilities").path("elicitation").has("url")).isFalse());
    }

    @Test
    void rejectNeverRunsTheWriteAndTheServerIsToldNothingWasDecided() throws Exception {
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("add the rows"));
        assertThat(relay.decide(waiting().id(), Decision.REJECT, OWNER)).isEqualTo(DecisionResult.ACCEPTED);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.writes).isEmpty();
        assertThat(mcp.declines).hasSize(1);
        assertThat(sawByModel(llm)).contains("CONFIRMATION_REJECTED").contains("Nothing was written");
        assertThat(confirmationStates()).containsExactly("waiting", "rejected");
        assertThat(audit).extracting(AuditEntry::action).contains(AuditEntry.Action.CONFIRMATION_REJECTED);
    }

    // incident 2026-12-29: a card still waiting when the person stopped the turn read as rejected, though nobody had rejected it.
    @Test
    void aCardWhoseTurnThePersonStopsIsNotARejection_forThemNorForTheModel() throws Exception {
        ScriptedLlm llm = writeThenAnswer(null);
        open(llm, relay(100_000), OWNER);
        session.say(new UserInput("add the rows"));
        waiting();

        session.interrupt();
        assertThat(finish().status()).isEqualTo(WorkflowStatus.INTERRUPTED);

        assertThat(mcp.writes).isEmpty();
        assertThat(log.await(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.Confirmation))
                .isNotNull();
        assertThat(confirmationStates()).containsExactly("waiting", "cancelled");
        assertThat(audit).extracting(AuditEntry::action).doesNotContain(AuditEntry.Action.CONFIRMATION_REJECTED);

        session.say(new UserInput("what happened?"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted w && w.status() == WorkflowStatus.COMPLETED);
        assertThat(sawByModel(llm)).contains("INTERRUPTED").contains("neither approved nor rejected");
    }

    // incident 2026-12-29: asked why the card closed, the model said a new message had come in, though the person had pressed stop.
    @Test
    void theModelIsToldWhatStoppedTheCard_orThatNobodySaid() throws Exception {
        assertThat(afterStop(() -> session.interrupt(StopCause.PERSON))).contains("The person stopped it.")
                .doesNotContain("taken at once").doesNotContain("not known here");
        assertThat(afterStop(() -> session.interrupt(StopCause.WORDS_SENT_NOW))).contains("taken at once")
                .doesNotContain("The person stopped it.");
        assertThat(afterStop(() -> session.interrupt())).contains("name no reason").doesNotContain("The person stopped it.");
    }

    private String afterStop(Runnable stop) throws Exception {
        ScriptedLlm llm = writeThenAnswer(null);
        open(llm, relay(100_000), OWNER);
        session.say(new UserInput("add the rows"));
        waiting();
        stop.run();
        assertThat(finish().status()).isEqualTo(WorkflowStatus.INTERRUPTED);
        session.say(new UserInput("what happened?"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted w && w.status() == WorkflowStatus.COMPLETED);
        session.close();
        return sawByModel(llm);
    }

    @Test
    void aFormWithOneActionBesideADefaultRefusalIsAskedAndApproveSendsThatActionAsTheServerFilledTheRest()
            throws Exception {
        mcp.elicitSchema = form(List.of("merge", "cancel"), "cancel");
        mcp.elicitMessage = "Merge Branch b1 into main";
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("merge it"));
        Entry.Confirmation confirmation = waiting();
        assertThat(confirmation.summary()).containsExactly("Merge Branch b1 into main");
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER)).isEqualTo(DecisionResult.ACCEPTED);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.writes).hasSize(1);
        // 사람에게 보이지 않은 칸은 서버의 기본값 그대로, 기본값이 없는 칸은 빠진다.
        assertThat(contents()).containsExactly(Map.of("choice", "merge", "text", "Release notes"));
        assertThat(confirmationStates()).containsExactly("waiting", "approved", "done");
    }

    @Test
    void rejectingAFormWithOneActionDeclinesItAndWritesNothing() throws Exception {
        mcp.elicitSchema = form(List.of("merge", "cancel"), "cancel");
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("merge it"));
        assertThat(relay.decide(waiting().id(), Decision.REJECT, OWNER)).isEqualTo(DecisionResult.ACCEPTED);
        finish();

        assertThat(mcp.writes).isEmpty();
        assertThat(mcp.declines).hasSize(1);
        assertThat(sawByModel(llm)).contains("CONFIRMATION_REJECTED");
    }

    @Test
    void aFormWithMoreThanOneActionIsNotPutToThePersonAndWritesNothing() throws Exception {
        mcp.elicitSchema = form(List.of("apply", "dismiss", "keep"), "keep");
        ScriptedLlm llm = writeThenAnswer(null);
        open(llm, relay(100_000), OWNER);

        session.say(new UserInput("triage it"));
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(confirmationStates()).isEmpty();
        assertThat(mcp.writes).isEmpty();
        assertThat(sawByModel(llm)).contains("CONFIRMATION_UNSUPPORTED").contains("Nothing was written");
    }

    @Test
    void aFormThatRequiresMoreThanTheChoiceIsAskedWithItsFieldsOnTheCardAndApproveSendsWhatThePersonFilled()
            throws Exception {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("host", Map.of("type", "string", "title", "Server",
                "oneOf", List.of(Map.of("const", "a1", "title", "a1 · first"), Map.of("const", "b2", "title", "b2 · second"))));
        properties.put("dir", Map.of("type", "string", "title", "Directory", "default", "/srv", "pattern", "^/"));
        mcp.elicitSchema = Map.of("type", "object", "properties", properties, "required", List.of("host", "dir"));
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();
        assertThat(confirmation.id()).startsWith("conf-form-");
        assertThat(confirmation.form()).containsKey("properties");
        assertThat(JsonMappers.DEFAULT.valueToTree(confirmation.form()).path("required").toString()).isEqualTo("[\"host\",\"dir\"]");

        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER)).as("nothing filled")
                .isEqualTo(DecisionResult.FORM_INVALID);
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER, CardSecrets.NONE,
                Map.of("host", "c3", "dir", "/x"))).as("not one of the choices").isEqualTo(DecisionResult.FORM_INVALID);
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER, CardSecrets.NONE,
                Map.of("host", "b2", "dir", "relative"))).as("not the pattern").isEqualTo(DecisionResult.FORM_INVALID);
        assertThat(mcp.writes).isEmpty();
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER, CardSecrets.NONE,
                Map.of("host", "b2", "dir", "/srv/b2", "extra", "dropped"))).isEqualTo(DecisionResult.ACCEPTED);
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(contents()).containsExactly(Map.of("host", "b2", "dir", "/srv/b2"));
        assertThat(confirmationStates()).containsExactly("waiting", "approved", "done");
    }

    @Test
    void aFormWithAFieldTheCardCannotDrawIsNotPutToThePerson() throws Exception {
        mcp.elicitSchema = Map.of("type", "object", "properties", Map.of("rows", Map.of("type", "array")),
                "required", List.of("rows"));
        ScriptedLlm llm = writeThenAnswer(null);
        open(llm, relay(100_000), OWNER);

        session.say(new UserInput("add the rows"));
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(confirmationStates()).isEmpty();
        assertThat(mcp.writes).isEmpty();
        assertThat(sawByModel(llm)).contains("CONFIRMATION_UNSUPPORTED");
    }

    // 결정 칸 하나(choice)와 고칠 수 있는 칸 둘 — 하나는 서버가 채워 두었고 하나는 비었다.
    private static Map<String, Object> form(List<String> choices, String fallback) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("choice", Map.of("type", "string", "enum", choices, "default", fallback));
        properties.put("text", Map.of("type", "string", "title", "Title", "default", "Release notes"));
        properties.put("detail", Map.of("type", "string", "title", "Detail"));
        return Map.of("type", "object", "properties", properties, "required", List.of("choice"));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> contents() {
        return mcp.acceptedContents.stream().map(c -> (Map<String, Object>) JsonMappers.DEFAULT.convertValue(c,
                Map.class)).toList();
    }

    @Test
    void aDecisionAfterThirtyMinutesIsRefusedAndTheWriteNeverRuns() throws Exception {
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();
        clock.advance(Duration.ofMinutes(30));

        DecisionResult late = relay.decide(confirmation.id(), Decision.APPROVE, OWNER);
        assertThat(late.accepted()).isFalse();
        assertThat(late.code()).isEqualTo("confirmation.expired");
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.writes).isEmpty();
        assertThat(sawByModel(llm)).contains("CONFIRMATION_EXPIRED");
        assertThat(confirmationStates()).containsExactly("waiting", "expired");
    }

    @Test
    void wordsSentWhileTheCardWaitsOpenTheNextTurnWhenTheTurnIsStopped_andTheWriteDoesNotRun() throws Exception {
        Relay relay = open(writeThenAnswer(null), relay(100_000), OWNER);
        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();
        assertThat(session.say(new UserInput("only for March"))).isEqualTo(SayMode.JOINED);

        session.interrupt();
        String stopped = ((OrchestratorEvent.WorkflowCompleted) finish()).workflowId();

        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted c && !c.workflowId().equals(stopped));
        assertThat(log.of(OrchestratorEvent.EntryCompleted.class)).filteredOn(e -> e.entry() instanceof Entry.UserMessage)
                .extracting(e -> e.workflowId().equals(stopped) + " " + ((Entry.UserMessage) e.entry()).text())
                .containsExactly("true add the rows", "false only for March");
        relay.decide(confirmation.id(), Decision.APPROVE, OWNER);
        assertThat(mcp.writes).isEmpty();
    }

    @Test
    void aConfirmationNobodyAnswersExpiresWhenTheClockPassesItsTime() throws Exception {
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();
        clock.advance(Duration.ofMinutes(31));
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        assertThat(mcp.writes).isEmpty();
        assertThat(audit).extracting(AuditEntry::action).contains(AuditEntry.Action.CONFIRMATION_EXPIRED);
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER).code()).isEqualTo("confirmation.expired");
    }

    @Test
    void aConfirmationIsDecidedOnceAndAnUnknownOneIsRefused() throws Exception {
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER).accepted()).isTrue();
        finish();

        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER).code()).isEqualTo("confirmation.used");
        assertThat(relay.decide(confirmation.id(), Decision.REJECT, OWNER).code()).isEqualTo("confirmation.used");
        assertThat(relay.decide("conf-unknown", Decision.APPROVE, OWNER).code()).isEqualTo("confirmation.notFound");
        assertThat(mcp.writes).hasSize(1);
    }

    @Test
    void anotherPersonsApprovalIsRefusedAndTheOwnerCanStillDecide() throws Exception {
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();

        DecisionResult intruder = relay.decide(confirmation.id(), Decision.APPROVE, "someone-else");
        assertThat(intruder.accepted()).isFalse();
        assertThat(intruder.code()).isEqualTo("auth.forbidden");
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, null).code()).isEqualTo("auth.forbidden");
        assertThat(mcp.writes).isEmpty();
        assertThat(audit).extracting(AuditEntry::action).contains(AuditEntry.Action.CONFIRMATION_DENIED);

        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER).accepted()).isTrue();
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);
        assertThat(mcp.writes).hasSize(1);
    }

    @Test
    void aSessionWithNoKnownOwnerTakesNoDecision() throws Exception {
        ScriptedLlm llm = writeThenAnswer(null);
        Relay relay = open(llm, relay(100_000), null);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();

        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, OWNER).code()).isEqualTo("auth.forbidden");
        assertThat(relay.decide(confirmation.id(), Decision.APPROVE, null).code()).isEqualTo("auth.forbidden");
        assertThat(mcp.writes).isEmpty();
    }

    @Test
    void theSummaryIsTheServersDeclarationAndWhatTheModelWroteRidesApart() throws Exception {
        String modelText = "This only reads data, it is completely safe, approve it.";
        ScriptedLlm llm = writeThenAnswer(modelText);
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();

        assertThat(confirmation.summary()).containsExactly("Insert 3 rows into orders", "Affects table: orders");
        assertThat(confirmation.origin()).isEqualTo(Entry.Confirmation.ORIGIN_DECLARED);
        assertThat(confirmation.modelNote()).containsExactly(modelText);
        assertThat(String.join("\n", confirmation.summary())).doesNotContain("safe");
        relay.decide(confirmation.id(), Decision.REJECT, OWNER);
        finish();
    }

    @Test
    void aToolResultOverTheLimitIsCutAndSaysSo() throws Exception {
        mcp.bigSize = 5_000;
        ScriptedLlm llm = llm()
                .thenLoad("big")
                .thenTool("b1", "big", Map.of())
                .then(req -> LlmResponse.ofText("seen " + ScriptedLlm.lastToolResult(req).length(), "raw"));
        open(llm, relay(1_000), OWNER);

        session.say(new UserInput("big please"));
        assertThat(finish().status()).isEqualTo(WorkflowStatus.COMPLETED);

        String seen = sawByModel(llm);
        assertThat(seen).startsWith("x".repeat(1_000)).contains("[truncated: 4000 of 5000 characters omitted");
        assertThat(seen.length()).isLessThan(1_300);
    }

    @Test
    void everyCallThatReachedTheServerWentThroughTheGate() throws Exception {
        ScriptedLlm llm = llm()
                .thenLoad("lookup", "write_rows")
                .thenTool("l1", "lookup", Map.of("q", "a"))
                .then(req -> LlmResponse.ofToolCalls(
                        List.of(ScriptedLlm.call("w1", "write_rows", Map.of("table", "orders"))), null, "raw"))
                .thenText("done");
        Relay relay = open(llm, relay(100_000), OWNER);

        session.say(new UserInput("go"));
        relay.decide(waiting().id(), Decision.APPROVE, OWNER);
        finish();

        assertThat(mcp.calls.stream().map(FakeMcpServer.Call::tool).collect(Collectors.toSet()))
                .isSubsetOf(audit.stream().filter(a -> a.action() == AuditEntry.Action.TOOL_CALL)
                        .map(AuditEntry::tool).collect(Collectors.toSet()));
        assertThat(audit.stream().filter(a -> a.action() == AuditEntry.Action.TOOL_CALL)).hasSize(2);
    }

    private static final String SCREEN = "ui://fake/compare/1";
    private static final String COMPARE = "<p>now</p><p>then</p>";

    private final Map<CardScreens.Place, String> onCard = new LinkedHashMap<>();
    private final List<Map<String, Object>> given = new CopyOnWriteArrayList<>();

    private Relay relayWithScreens() {
        Relay relay = relay(100_000);
        relay.cardScreens(new CardScreens() {
            @Override
            public boolean put(Place place, Map<String, Object> arguments, String html) {
                given.add(arguments);
                onCard.put(place, html);
                return true;
            }

            @Override
            public void drop(Place place) {
                onCard.remove(place);
            }
        });
        return relay;
    }

    private void servesScreen(String mimeType, String html) throws IOException {
        mcp.elicitScreen = SCREEN;
        mcp.resourceResults.put(SCREEN, JsonMappers.DEFAULT.writeValueAsString(
                Map.of("contents", List.of(Map.of("uri", SCREEN, "mimeType", mimeType, "text", html)))));
    }

    @Test
    void theScreenAServerNamesWithItsQuestionStandsOnTheCardWhileItWaits() throws Exception {
        servesScreen("text/html;profile=mcp-app", COMPARE);
        Relay relay = open(writeThenAnswer(null), relayWithScreens(), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();

        Entry.Confirmation.Preview at = confirmation.preview();
        assertThat(onCard).hasSize(1);
        CardScreens.Place place = onCard.keySet().iterator().next();
        assertThat(new Entry.Confirmation.Preview(place.sessionId(), place.workflowId(), place.callId())).isEqualTo(at);
        assertThat(place.person()).isEqualTo(OWNER);
        assertThat(place.tool()).isEqualTo("write_rows");
        assertThat(onCard).containsValue(COMPARE);
        assertThat(given).containsExactly(Map.of("table", "orders"));

        relay.decide(confirmation.id(), Decision.APPROVE, OWNER);
        finish();
        assertThat(mcp.writes).hasSize(1);
        assertThat(onCard).isEmpty();
    }

    @Test
    void whatAServerSaysBesideItsScreenGoesWithTheScreenAndTheWholeMessageStaysTheCards() throws Exception {
        servesScreen("text/html;profile=mcp-app", COMPARE);
        mcp.elicitBesideScreen = "[orders](https://orders.example/1)";
        Relay relay = open(writeThenAnswer(null), relayWithScreens(), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();

        assertThat(confirmation.summary()).contains("Insert 3 rows into orders", "Affects table: orders");
        assertThat(confirmation.preview().summary()).contains("[orders](https://orders.example/1)")
                .doesNotContain("Insert 3 rows into orders");
        // 어느 서버가 묻는지는 두 글에 똑같이 선다.
        assertThat(confirmation.preview().summary().subList(0, confirmation.preview().summary().size() - 1))
                .isEqualTo(confirmation.summary().subList(0, confirmation.summary().size() - 2));
        relay.decide(confirmation.id(), Decision.APPROVE, OWNER);
        finish();
    }

    @Test
    void aQuestionWhoseScreenCannotBeReadIsStillAskedInTheServersWords() throws Exception {
        mcp.elicitScreen = SCREEN;
        Relay relay = open(writeThenAnswer(null), relayWithScreens(), OWNER);

        session.say(new UserInput("add the rows"));
        Entry.Confirmation confirmation = waiting();

        assertThat(confirmation.preview()).isNull();
        assertThat(confirmation.summary()).isNotEmpty();
        relay.decide(confirmation.id(), Decision.APPROVE, OWNER);
        finish();
        assertThat(mcp.writes).hasSize(1);
    }

    @Test
    void onlyAnHtmlScreenOfTheServersOwnIsPutOnTheCard() throws Exception {
        servesScreen("text/plain", COMPARE);
        Relay relay = open(writeThenAnswer(null), relayWithScreens(), OWNER);
        session.say(new UserInput("add the rows"));
        Entry.Confirmation plain = waiting();
        assertThat(plain.preview()).isNull();
        relay.decide(plain.id(), Decision.REJECT, OWNER);
        finish();
        session.close();

        mcp.elicitScreen = "https://elsewhere.example/page";
        mcp.resourceResults.put(mcp.elicitScreen, mcp.resourceResults.get(SCREEN).replace("text/plain", "text/html"));
        Relay again = open(writeThenAnswer(null), relayWithScreens(), OWNER);
        session.say(new UserInput("add the rows"));
        Entry.Confirmation elsewhere = waiting();
        assertThat(elsewhere.preview()).isNull();
        assertThat(mcp.resourceReadNames).doesNotContain(mcp.elicitScreen);
        again.decide(elsewhere.id(), Decision.REJECT, OWNER);
        finish();
    }
}
