package com.daquv.quviagent.trigger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpServer;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.trigger.TestSourceServer.Speaks;

/**
 * invariant — an MCP trigger turns each new item of its owner's MCP Server into one turn, whether the server offers
 * resource subscription (in either protocol revision) or only a tool to call, and quring's code knows no server: what to
 * read and where an item, its cursor and its keys stand are the trigger's own settings. With two instances looking at the
 * same moment an item still runs once, and items with one target key continue in one conversation. Items that were there
 * before the trigger was switched on are not events. A read that failed is not "nothing new": it is counted and told, the
 * cursor stays, and what came meanwhile runs once the server answers again. A read that fails right after a failed fire
 * says nothing more, and one that fails after a good read is told even while that fire's failure still counts.
 * A read whose turn did not come, because other servers held every reader, is no failure of its own server: nothing is
 * counted, and it is read first at the next look.
 *
 * Rule: PTG-I15, PTG-I18
 */
@SpringBootTest
class McpSourceTest extends TriggerRig {

    private static final String ITEMS = "/items";

    private final TestClock clock = new TestClock(Instant.now());
    private final List<McpSource> made = new ArrayList<>();
    private final Map<McpSource, SourceSubscriptions> subscriptions = new HashMap<>();
    private TestSourceServer server;
    private Duration wait = Duration.ofSeconds(McpSource.WAIT_SECONDS);
    private volatile RuntimeException rulesBreak;

    /** 같은 DB 를 보는 인스턴스 하나 — 구독은 제 것을 쥐고, lease 는 늘 쥔 것으로 두어 둘이 정말로 겹쳐 돈다. */
    private final class Instance {
        final McpSource source = source();
        final TriggerService service = new TriggerService(records(), TriggerConfig.sources(finished, source), clock);
        final TriggerScheduler scheduler;

        Instance(int maxFiresPerTick) {
            scheduler = new TriggerScheduler(records(), TriggerConfig.sources(finished, source),
                    firing(opened, clock), TriggerScheduler.Lease.ALWAYS, clock, maxFiresPerTick, 0, 60_000);
        }
    }

    @BeforeEach
    void fresh() {
        clean();
    }

    @AfterEach
    void stop() {
        made.forEach(McpSource::close);
        if (server != null) {
            server.close();
        }
    }

    @ParameterizedTest
    @EnumSource(Speaks.class)
    void eachNewItemContinuesInTheOneConversation_andTwoInstancesRunItOnce(Speaks speaks) throws Exception {
        server = new TestSourceServer(speaks);
        server.add(OWNER, item(1, "a"));
        QuringTrigger trigger = create(OWNER, reading(speaks), "/repo", null);
        List<Instance> both = List.of(new Instance(20), new Instance(20));
        until(both, () -> speaks == Speaks.TOOL_ONLY || server.listening() == 2);

        server.add(OWNER, item(2, "a"));
        until(both, () -> !opened.starts.isEmpty());
        server.add(OWNER, item(3, "a"));
        until(both, () -> !opened.nexts.isEmpty());
        for (int i = 0; i < 3; i++) {
            tick(both);
        }

        assertThat(opened.starts).singleElement().satisfies(s -> {
            assertThat(s.owner()).isEqualTo(OWNER);
            assertThat(s.text()).contains("\"id\":2").doesNotContain("\"id\":1");
        });
        assertThat(opened.nexts).singleElement().satisfies(n -> {
            assertThat(n.session()).isEqualTo("c-trigger-1");
            assertThat(n.text()).contains("\"id\":3").doesNotContain("\"id\":2");
        });
        assertThat(records().latest(trigger.getTriggerId(), 10)).hasSize(2);
        assertThat(told).as("an event that ran is told by its answer").isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Speaks.class)
    void eachOwnerReadsAsThemselvesAndGetsTheirOwnConversation(Speaks speaks) throws Exception {
        server = new TestSourceServer(speaks);
        create(OWNER, reading(speaks), "/repo", null);
        create(OTHER, reading(speaks), "/repo", null);
        List<Instance> both = List.of(new Instance(20), new Instance(20));
        until(both, () -> speaks == Speaks.TOOL_ONLY || server.listening() == 4);

        server.add(OWNER, item(1, "a"));
        server.add(OTHER, item(7, "a"));
        until(both, () -> opened.starts.size() >= 2);
        tick(both);

        assertThat(opened.starts).hasSize(2);
        assertThat(opened.starts).filteredOn(s -> s.owner().equals(OWNER)).singleElement()
                .satisfies(s -> assertThat(s.text()).contains("\"id\":1").doesNotContain("\"id\":7"));
        assertThat(opened.starts).filteredOn(s -> s.owner().equals(OTHER)).singleElement()
                .satisfies(s -> assertThat(s.text()).contains("\"id\":7").doesNotContain("\"id\":1"));
    }

    @Test
    void aNotificationAsksForATickAtOnce_andAnEndedSubscriptionIsMadeAgainAndMissesNothing() throws Exception {
        server = new TestSourceServer(Speaks.LISTEN);
        create(OWNER, reading(Speaks.LISTEN), null, null);
        Instance one = new Instance(20);
        AtomicInteger woken = new AtomicInteger();
        one.source.onDue(woken::incrementAndGet);
        until(List.of(one), () -> server.listening() == 1 && woken.get() > 0);
        int before = woken.get();

        server.add(OWNER, item(1, "a"));
        await(() -> woken.get() > before);
        // 알림이 부른 읽기를 끝내고 끊는다 — 남겨 두면 옛 구독의 그 읽기가 2 까지 가져와, 다시 구독했는지 보지 못한다.
        until(List.of(one), () -> opened.starts.size() == 1);

        server.endStreams();
        server.add(OWNER, item(2, "a"));
        until(List.of(one), () -> opened.starts.size() == 2 && server.listening() == 1);
    }

    @Test
    void theStoredCallCarriesTheCursor_andATickCutByItsBudgetRunsTheRestOnce_inOrder() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        server.add(OWNER, item(1, "a"));
        QuringTrigger trigger = create(OWNER, reading(Speaks.TOOL_ONLY), null, null);
        List<Instance> one = List.of(new Instance(2));
        server.add(OWNER, item(3, "x"));
        server.add(OWNER, item(2, "a"));
        server.add(OWNER, item(3, "y"));
        server.add(OWNER, item(3, "z"));
        server.add(OWNER, item(4, "a"));

        tick(one);

        assertThat(opened.starts).hasSize(2);
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().getCursorValue())
                .as("items that share a cursor are not split by it").isEqualTo("2");
        tick(one);
        tick(one);
        tick(one);
        assertThat(opened.starts).extracting(s -> s.text().replaceAll("(?s).*\"id\":(\\d+),\"repo\":\"(.)\".*", "$1$2"))
                .containsExactly("2a", "3x", "3y", "3z", "4a");
        assertThat(server.lastArguments.path("after").asInt()).isEqualTo(4);
        assertThat(server.lastArguments.path("state").asText()).as("the stored arguments").isEqualTo("open");
    }

    @Test
    void aFailedReadIsToldOnceAndMovesNothing_andWhatCameMeanwhileRunsWhenItAnswersAgain() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        server.add(OWNER, item(1, "a"));
        QuringTrigger trigger = create(OWNER, reading(Speaks.TOOL_ONLY), null, null);
        List<Instance> one = List.of(new Instance(20));
        server.failing = "the service is away";
        server.add(OWNER, item(2, "a"));

        tick(one);
        tick(one);

        assertThat(opened.starts).isEmpty();
        assertThat(told).extracting(Told::code).containsExactly(Entry.SystemMessage.TRIGGER_FAILED);
        assertThat(records().find(trigger.getTriggerId())).get().satisfies(t -> {
            assertThat(t.getReadError()).contains("the service is away");
            assertThat(t.getCursorValue()).isEqualTo("1");
            assertThat(t.getReadFailureCount()).isEqualTo(2);
        });

        server.failing = null;
        tick(one);

        assertThat(opened.starts).hasSize(1);
        assertThat(records().find(trigger.getTriggerId())).get().satisfies(t -> {
            assertThat(t.getReadError()).isNull();
            assertThat(t.getReadFailureCount()).isZero();
        });
    }

    @Test
    void aReadThatFailsAfterAGoodOneIsToldWhileAFailedFireStillCounts_butNotRightAfterThatFire() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        QuringTrigger trigger = create(OWNER, reading(Speaks.TOOL_ONLY), null, null);
        List<Instance> one = List.of(new Instance(20));
        opened.breaks = new IllegalStateException("down");
        server.add(OWNER, item(1, "a"));
        tick(one);
        assertThat(told).hasSize(1);

        server.failing = "the consent ended";
        tick(one);
        assertThat(told).as("the fire just before it failed").hasSize(1);

        server.failing = null;
        tick(one);
        server.failing = "the consent ended";
        tick(one);
        tick(one);

        assertThat(told).extracting(Told::code).containsExactly(Entry.SystemMessage.TRIGGER_FAILED,
                Entry.SystemMessage.TRIGGER_FAILED);
        assertThat(told.get(1).reason()).contains("the consent ended");
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().failures()).isEqualTo(3);
    }

    @Test
    void aReadWhoseTurnDidNotComeIsNoFailure_andIsReadFirstAtTheNextLook() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        List<QuringTrigger> hanging = lastIsTheOwners(10);
        QuringTrigger healthy = hanging.remove(9);
        server.add(OWNER, item(1, "a"));
        server.slow.put(OTHER, Duration.ofMinutes(1));
        wait = Duration.ofSeconds(3);
        List<Instance> one = List.of(new Instance(20));

        tick(one);

        assertThat(hanging).extracting(this::readFailures).containsExactly(1, 1, 1, 1, 1, 1, 1, 1, 0);
        assertThat(records().find(hanging.get(0).getTriggerId()).orElseThrow().getReadError())
                .contains("did not answer within 3 seconds");
        assertThat(records().find(healthy.getTriggerId())).get().satisfies(t -> {
            assertThat(t.getReadError()).isNull();
            assertThat(t.getReadFailureCount()).isZero();
        });
        assertThat(told).extracting(Told::triggerId).doesNotContain(healthy.getTriggerId());

        tick(one);

        assertThat(opened.starts).singleElement().satisfies(s -> assertThat(s.owner()).isEqualTo(OWNER));
        assertThat(readFailures(hanging.get(8))).isEqualTo(1);
    }

    @Test
    void aReadThatBeganTooLateToBeAnsweredIsNoFailure() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        QuringTrigger late = lastIsTheOwners(9).get(8);
        server.slow.put(OTHER, Duration.ofMillis(1500));
        server.slow.put(OWNER, Duration.ofMinutes(1));
        wait = Duration.ofSeconds(3);
        List<Instance> one = List.of(new Instance(20));

        tick(one);
        assertThat(readFailures(late)).isZero();

        tick(one);
        assertThat(readFailures(late)).as("read first, it had the whole wait").isEqualTo(1);
    }

    @Test
    void aFaultOfQuringsOwnIsRecordedAsItsOwn() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        QuringTrigger trigger = create(OWNER, reading(Speaks.TOOL_ONLY), null, null);
        List<Instance> one = List.of(new Instance(20));
        rulesBreak = new IllegalArgumentException("the Group restrictions could not be read");

        tick(one);

        assertThat(records().find(trigger.getTriggerId()).orElseThrow().getReadError())
                .contains("an internal error", "the Group restrictions could not be read").doesNotContain("did not answer");
    }

    @ParameterizedTest
    @EnumSource(Speaks.class)
    void fiveFailedReadsInARowSwitchTheTriggerOff(Speaks speaks) throws Exception {
        server = new TestSourceServer(speaks);
        QuringTrigger trigger = create(OWNER, reading(speaks), null, null);
        List<Instance> one = List.of(new Instance(20));
        server.failing = "the service is away";
        server.add(OWNER, item(2, "a"));

        until(one, () -> !records().find(trigger.getTriggerId()).orElseThrow().on());

        assertThat(records().find(trigger.getTriggerId()).orElseThrow().getDisabledReason())
                .contains("5 failures in a row");
        assertThat(told).extracting(Told::code).containsExactly(Entry.SystemMessage.TRIGGER_FAILED,
                Entry.SystemMessage.TRIGGER_OFF);
        tick(one);
        // 서버는 쓸 때에야 끊긴 연결을 안다.
        await(() -> {
            server.add(OWNER, item(3, "a"));
            return server.listening() == 0;
        });
    }

    @Test
    void aSubscriptionTheServerDoesNotAcceptIsCountedAndTold_andSwitchesTheTriggerOff() throws Exception {
        server = new TestSourceServer(Speaks.LISTEN);
        QuringTrigger trigger = create(OWNER, reading(Speaks.LISTEN), null, null);
        List<Instance> one = List.of(new Instance(20));
        server.honoursNothing = true;

        until(one, () -> !told.isEmpty());

        assertThat(told).extracting(Told::code).containsExactly(Entry.SystemMessage.TRIGGER_FAILED);
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().getReadError())
                .contains("the subscription failed", "did not accept");

        until(one, () -> !records().find(trigger.getTriggerId()).orElseThrow().on());

        assertThat(told).extracting(Told::code).containsExactly(Entry.SystemMessage.TRIGGER_FAILED,
                Entry.SystemMessage.TRIGGER_OFF);
    }

    @Test
    void aTriggerWhoseSubscriptionFailedTakesNewSettingsWhileItIsOn() throws Exception {
        server = new TestSourceServer(Speaks.LISTEN);
        QuringTrigger trigger = create(OWNER, reading(Speaks.LISTEN), null, null);
        Instance one = new Instance(20);
        server.honoursNothing = true;
        until(List.of(one), () -> !told.isEmpty());
        await(() -> subscriptions.get(one.source).state(trigger.getTriggerId()) == SourceSubscriptions.State.FAILED);
        server.honoursNothing = false;

        one.service.update(OWNER, trigger.getTriggerId(),
                changing(new McpSettings(null, "test://other", null, null, null, null, null, null)));
        // 서버는 거절한 스트림도 쓸 때까지 쥔 것으로 센다 — 구독이 섰는지는 이쪽에서 본다.
        until(List.of(one), () -> subscriptions.get(one.source).state(trigger.getTriggerId())
                == SourceSubscriptions.State.SUBSCRIBED);
        server.add(OWNER, item(1, "a"));
        until(List.of(one), () -> !opened.starts.isEmpty());

        assertThat(records().find(trigger.getTriggerId())).get().satisfies(t -> {
            assertThat(t.getResourceUri()).isEqualTo("test://other");
            assertThat(t.getReadError()).isNull();
        });
    }

    @Test
    void settingsChangedWhileATickRunsKeepTheirOwnCursor() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        server.add(OWNER, "{\"id\":100,\"n\":1}");
        QuringTrigger trigger = create(OWNER, new McpSettings("test", null, "ListItems", null, 1, ITEMS, "/id", null),
                null, null);
        Instance one = new Instance(20);
        server.add(OWNER, "{\"id\":101,\"n\":2}");
        opened.meanwhile = () -> one.service.update(OWNER, trigger.getTriggerId(),
                changing(new McpSettings(null, null, null, null, null, null, "/n", null)));

        tick(List.of(one));

        assertThat(records().find(trigger.getTriggerId()).orElseThrow().getCursorValue()).isEqualTo("2");
        opened.meanwhile = () -> {
        };
        server.add(OWNER, "{\"id\":102,\"n\":3}");
        tick(List.of(one));
        assertThat(opened.starts).hasSize(2);
        assertThat(opened.starts.get(1).text()).contains("\"id\":102");
    }

    @Test
    void aReadThatFailedUnderTheOldSettingsIsNotCountedAgainstTheNew() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        server.add(OWNER, item(1, "a"));
        QuringTrigger read = create(OWNER, reading(Speaks.TOOL_ONLY), null, null);
        new Instance(20).service.update(OWNER, read.getTriggerId(),
                changing(new McpSettings(null, null, null, null, 5, null, null, null)));

        firing(opened, clock).readFailed(read, TriggerSource.Polled.failed("the service is away", null));

        assertThat(told).isEmpty();
        assertThat(records().find(read.getTriggerId())).get().satisfies(t -> {
            assertThat(t.failures()).isZero();
            assertThat(t.getReadError()).isNull();
            assertThat(t.getNextFireAt()).isNotNull();
        });
    }

    @Test
    void theEventKeyPlaceDecidesWhatIsTheSameEvent() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        create(OWNER, reading(Speaks.TOOL_ONLY), null, "/repo");
        List<Instance> one = List.of(new Instance(20));
        server.add(OWNER, item(1, "a"));
        server.add(OWNER, item(2, "a"));
        server.add(OWNER, item(3, "b"));

        tick(one);

        assertThat(opened.starts).extracting(s -> s.text().contains("\"id\":1") ? 1 : 3).containsExactly(1, 3);
    }

    @Test
    void anItemTooLargeForAMessageIsRefusedWithoutCountingAgainstTheTrigger() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        QuringTrigger trigger = create(OWNER, reading(Speaks.TOOL_ONLY), null, null);
        server.add(OWNER, item(1, "a".repeat(TriggerFiring.MAX_ITEM_BYTES)));

        tick(List.of(new Instance(20)));

        assertThat(opened.starts).isEmpty();
        assertThat(records().latest(trigger.getTriggerId(), 1)).singleElement().satisfies(f -> {
            assertThat(f.getStatus()).isEqualTo(FireStatus.REFUSED);
            assertThat(f.getReason()).contains("larger than 16 KB");
        });
        assertThat(records().find(trigger.getTriggerId()).orElseThrow().getFailureCount()).isZero();
    }

    @Test
    void whatCannotBeReadIsRefusedBeforeItIsSaved() throws Exception {
        server = new TestSourceServer(Speaks.TOOL_ONLY);
        McpSettings good = reading(Speaks.TOOL_ONLY);

        refused(new McpSettings("nowhere", null, "ListItems", null, 1, ITEMS, "/id", null), "registered");
        refused(new McpSettings("test", null, "Missing", null, 1, ITEMS, "/id", null), "no tool Missing");
        refused(new McpSettings("test", null, "CloseItem", null, 1, ITEMS, "/id", null), "readOnlyHint");
        refused(new McpSettings("test", TestSourceServer.RESOURCE, null, null, null, ITEMS, "/id", null),
                "no resource subscription");
        refused(new McpSettings("test", null, "ListItems", null, null, ITEMS, "/id", null), "pollMinutes");
        refused(new McpSettings("test", null, "ListItems", null, 1, "/rows", "/id", null), "items path");
        server.add(OWNER, item(1, "a"));
        refused(new McpSettings("test", null, "ListItems", null, 1, ITEMS, "/missing", null), "cursor path");
        server.failing = "the service is away";
        refused(good, "the service is away");
        assertThat(records().ownedBy(OWNER)).isEmpty();
    }

    private void refused(McpSettings settings, String why) {
        assertThatThrownBy(() -> create(OWNER, settings, null, null)).isInstanceOf(TriggerRefused.class)
                .hasMessageContaining(why);
    }

    /** 살피는 차례대로 — 맨 뒤의 것만 OWNER 의 것이고 나머지는 OTHER 의 것이다. 차례는 id 순이고 id 는 만든 순서가 아니다. */
    private List<QuringTrigger> lastIsTheOwners(int count) {
        for (int i = 0; i < count; i++) {
            create(OTHER, reading(Speaks.TOOL_ONLY), null, null);
        }
        List<QuringTrigger> inTurn = new ArrayList<>(records().polled());
        jdbc.update("UPDATE quring_trigger SET owner_id = ? WHERE trigger_id = ?", OWNER,
                inTurn.get(count - 1).getTriggerId());
        return inTurn;
    }

    private int readFailures(QuringTrigger trigger) {
        return records().find(trigger.getTriggerId()).orElseThrow().getReadFailureCount();
    }

    private static McpSettings reading(Speaks speaks) {
        return speaks == Speaks.TOOL_ONLY
                ? new McpSettings("test", null, "ListItems", "{\"state\":\"open\"}", 1, ITEMS, "/id", "after")
                : new McpSettings("test", TestSourceServer.RESOURCE, null, null, null, ITEMS, "/id", null);
    }

    private static TriggerService.Draft changing(McpSettings settings) {
        return new TriggerService.Draft(null, null, null, null, null, null, null, null, null, settings);
    }

    private static String item(int id, String repo) {
        return "{\"id\":" + id + ",\"repo\":\"" + repo + "\"}";
    }

    private QuringTrigger create(String owner, McpSettings settings, String targetKeyPath, String eventKeyPath) {
        TriggerService service = new TriggerService(records(), TriggerConfig.sources(finished, source()), clock);
        TriggerService.Draft draft = new TriggerService.Draft("Read items", TriggerSourceKind.MCP, null, null, null,
                "Handle it.", null, eventKeyPath, targetKeyPath, settings);
        return service.create(owner, UNIVERSE, service.checkCreate(owner, UNIVERSE, draft)).trigger();
    }

    private McpSource source() {
        PersonRuns runs = new PersonRuns() {
            @Override
            public boolean startRun(String userId) {
                return true;
            }

            @Override
            public boolean isUsable(String userId) {
                return true;
            }
        };
        PersonMcpTokens tokens = (person, address) -> TestPeople.MINTED + person;
        SourceServers reads = new SourceServers(new Relay(), runs, tokens,
                new AttachedServers(() -> List.of(new McpServer("test", server.url(), false, false))),
                (person, universe) -> {
                    if (rulesBreak != null) {
                        throw rulesBreak;
                    }
                    return ToolRules.NONE;
                });
        SourceSubscriptions held = new SourceSubscriptions(reads, clock);
        McpSource source = new McpSource(reads, held, wait);
        made.add(source);
        subscriptions.put(source, held);
        return source;
    }

    /** 1분 뒤의 tick — 인스턴스들이 나란히 돈다. */
    private void tick(List<Instance> instances) {
        clock.advance(Duration.ofSeconds(61));
        CompletableFuture.allOf(instances.stream().map(i -> CompletableFuture.runAsync(i.scheduler::runTick))
                .toArray(CompletableFuture[]::new)).join();
    }

    private void until(List<Instance> instances, BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 100 && !done.getAsBoolean(); i++) {
            tick(instances);
            Thread.sleep(50);
        }
        assertThat(done.getAsBoolean()).as("within 100 ticks").isTrue();
    }

    private static void await(BooleanSupplier done) throws InterruptedException {
        for (int i = 0; i < 200 && !done.getAsBoolean(); i++) {
            Thread.sleep(25);
        }
        assertThat(done.getAsBoolean()).as("within 5 seconds").isTrue();
    }
}
