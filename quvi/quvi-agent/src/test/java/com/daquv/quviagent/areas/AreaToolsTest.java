package com.daquv.quviagent.areas;


import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.DecisionResult;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — what the screen can change, the conversation changes only through a confirmation card the person presses,
 * as that person: nothing changes before the press, a person whose roles do not open the area is refused, and a secret
 * typed into the card reaches the write and nowhere else — not the tool's result, the conversation's entries or the audit.
 * What a card draws beside its values is there only while it waits, and a file it was made from is written as it was then.
 * A person whom a role gate refuses — at the read, at the call or when the card is pressed — leaves one refused Permission
 * line naming the role; an area closed for another reason leaves none.
 *
 * Rule: AGH-I35, AU-C11, TSC-I6
 */
@ExtendWith(InEnglish.class)
class AreaToolsTest {

    private static final String SECRET = "sk-test-4fG7hJ9kL2mN5pQ8rS1tV";

    /** A setting held in memory — the "service" the screen and the tool both write. */
    private static final class Notes implements SettingArea {
        final Map<String, String> stored = new LinkedHashMap<>(Map.of("title", "old"));
        final Set<String> mayEdit = new HashSet<>(Set.of("root"));
        final Set<String> mayRead = new HashSet<>(Set.of("root", "reader"));
        final List<String> writtenBy = new ArrayList<>();
        final AtomicInteger writes = new AtomicInteger();
        volatile String lastSecret;
        volatile CardPreview shown;
        volatile String closedBecause;

        @Override
        public Optional<String> closedBecause(String person) {
            return Optional.ofNullable(closedBecause);
        }

        @Override
        public Optional<String> editGate() {
            return Optional.of("role:SYSTEM_ADMIN");
        }

        @Override
        public String name() {
            return "notes";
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
            return mayRead.contains(person);
        }

        @Override
        public boolean mayEdit(String person) {
            return mayEdit.contains(person);
        }

        @Override
        public Set<String> ops() {
            return Set.of("set", "test");
        }

        @Override
        public List<SettingField> fields() {
            return List.of(SettingField.of("title", "string", "The title"), SettingField.secret("token", "A token"));
        }

        @Override
        public Object read(String person) {
            return Map.of("title", stored.get("title"), "tokenStored", stored.containsKey("token"));
        }

        @Override
        public SettingPlan plan(String person, SettingEdit edit) {
            List<ConfirmCard.Change> changes = new ArrayList<>();
            if (edit.values().containsKey("title") && !edit.text("title").equals(stored.get("title"))) {
                changes.add(AreaSupport.change("title", stored.get("title"), edit.text("title")));
            }
            if (edit.value("token") != null) {
                changes.add(AreaSupport.changeNamed("token", "Token", null, CardValue.word("typedOnCard")));
            }
            if ("shared".equals(edit.text("title"))) {
                changes.add(AreaSupport.changeNamed("who reads it", "Who can read it", "you", "everyone"));
            }
            if ("bad".equals(edit.text("title"))) {
                throw SettingRefusal.invalid("bad is no title");
            }
            return new SettingPlan("note", changes, null, "loud".equals(edit.text("title")) ? "Everyone hears it." : null)
                    .showing(shown).leading("Changes the note.");
        }

        @Override
        public Object test(String person, SettingEdit edit) {
            return Map.of("ok", true);
        }

        @Override
        public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
            writes.incrementAndGet();
            writtenBy.add(person);
            if (edit.values().containsKey("title")) {
                stored.put("title", edit.text("title"));
            }
            if (edit.value("token") != null) {
                lastSecret = secrets.get("token");
                stored.put("token", "sealed");
            }
            return read(person);
        }
    }

    private Notes notes;
    private Relay relay;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final List<AuditEntry> audit = new CopyOnWriteArrayList<>();
    private WorkflowControl control;

    @BeforeEach
    void setUp() {
        notes = new Notes();
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), audit::add);
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    private EditAreasTool edit(String person) {
        ToolGate gate = relay.gate(person, "conv-1", McpClient.none());
        return new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(List.of(notes), null, audit::add), person, gate);
    }

    private GetAreasTool read(String person) {
        return new GetAreasTool(SettingBundle.SETTINGS, new SettingAreas(List.of(notes), null, audit::add), person);
    }

    private List<String> refusedGates() {
        return audit.stream().filter(a -> a.action() == AuditEntry.Action.PERMISSION_REFUSED)
                .map(a -> a.actor() + " " + a.tool() + " " + a.code()).toList();
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private CompletableFuture<String> start(EditAreasTool tool, Map<String, Object> arguments) {
        return CompletableFuture.supplyAsync(() -> tool.execute(control, "call-1", "EditSettings", arguments));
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

    private boolean aCardWasPutUp() {
        return events.stream().anyMatch(e -> e instanceof OrchestratorEvent.EntryStarted s
                && s.entry() instanceof Entry.Confirmation);
    }

    private static JsonNode json(String text) throws Exception {
        return JsonMappers.DEFAULT.readTree(text);
    }

    // ===== 카드에 서는 화면 =====

    @Test
    void aPreviewIsThereOnlyWhileItsCardWaitsAndOneThatCannotBePutUpAsksNothing() throws Exception {
        Set<CardPreview.Place> there = ConcurrentHashMap.newKeySet();
        AtomicBoolean room = new AtomicBoolean(true);
        notes.shown = new CardPreview() {
            @Override
            public boolean put(Place place) {
                return room.get() && there.add(place);
            }

            @Override
            public void drop(Place place) {
                there.remove(place);
            }
        };
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        Entry.Confirmation card = awaitCard();

        assertThat(there).singleElement().isEqualTo(new CardPreview.Place("conv-1", "workflow-1", card.preview().callId(),
                "root"));
        relay.decide(card.id(), Decision.REJECT, "root");
        running.get(10, TimeUnit.SECONDS);
        assertThat(there).isEmpty();

        room.set(false);
        events.clear();
        JsonNode refused = json(edit("root").execute(control, "call-2", "EditSettings", args("area", "notes", "op", "set",
                "values", args("title", "new"))));
        assertThat(refused.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(aCardWasPutUp()).isFalse();
    }

    @Test
    void whatIsWrittenIsTheFileTheCardShowedEvenWhenItChangesMeanwhile() throws Exception {
        AtomicReference<String> file = new AtomicReference<>("seen");
        List<String> read = new CopyOnWriteArrayList<>();
        SettingArea fromFile = new FromFile(read);
        EditAreasTool tool = new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(List.of(fromFile)), "root",
                relay.gate("root", "conv-1", McpClient.none()), (name, max) -> file.get().getBytes(StandardCharsets.UTF_8));
        CompletableFuture<String> running = start(tool, args("area", "page", "op", "set", "values", args("file", "a.html")));
        Entry.Confirmation card = awaitCard();

        file.set("swapped");
        relay.decide(card.id(), Decision.APPROVE, "root");
        running.get(10, TimeUnit.SECONDS);

        assertThat(read).containsExactly("seen", "seen");
    }

    /** An area that reads a file for its card and again for its write. */
    private record FromFile(List<String> read) implements SettingArea {

        @Override
        public String name() {
            return "page";
        }

        @Override
        public SettingBundle bundle() {
            return SettingBundle.SETTINGS;
        }

        @Override
        public String summary() {
            return "A page";
        }

        @Override
        public String screen() {
            return "Settings, Page";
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
            return Set.of("set");
        }

        @Override
        public List<SettingField> fields() {
            return List.of(SettingField.of("file", "string", "The file"));
        }

        @Override
        public Object read(String person) {
            return Map.of();
        }

        @Override
        public SettingPlan plan(String person, SettingEdit edit) {
            return SettingPlan.of("page", List.of(AreaSupport.changeNamed("page", "Page", null, take(edit)))).leading("Changes the page.");
        }

        @Override
        public Object apply(String person, SettingEdit edit, CardSecrets secrets) {
            return Map.of("page", take(edit));
        }

        private String take(SettingEdit edit) {
            read.add(new String(edit.files().read(edit.text("file"), 100), StandardCharsets.UTF_8));
            return read.get(read.size() - 1);
        }
    }

    // ===== 대화에 남은 결과 =====

    // incident 2026-12-29 — asked again for a value the person had since changed elsewhere, the agent called no tool and
    // answered "already set" from the result an earlier turn left in the conversation.
    @Test
    void whatAReadOrAWriteLeavesInTheConversationSaysItHoldsForThatCallOnly() throws Exception {
        JsonNode read = json(read("root").execute(control, "call-0", "ReadSettings", args("area", "notes")));
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        relay.decide(awaitCard().id(), Decision.APPROVE, "root");
        JsonNode written = json(running.get(10, TimeUnit.SECONDS));

        assertThat(List.of(read, written)).allSatisfy(result -> assertThat(result.path("data").path("standsAsOf").asText())
                .contains("later turn", "ReadSettings", "EditSettings"));

        notes.stored.put("title", "changed on the screen");
        events.clear();
        CompletableFuture<String> again = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        Entry.Confirmation card = awaitCard();
        assertThat(card.changes().get(0).from()).isEqualTo("changed on the screen");
        relay.decide(card.id(), Decision.APPROVE, "root");
        again.get(10, TimeUnit.SECONDS);

        JsonNode same = json(edit("root").execute(control, "call-3", "EditSettings", args("area", "notes", "op", "set",
                "values", args("title", "new"))));
        assertThat(same.path("error").path("code").asText()).isEqualTo("NO_OP_EDIT");
    }

    // ===== 카드를 누르지 않으면 =====

    @Test
    void nothingChangesBeforeThePressAndARejectedCardChangesNothingAtAll() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        Entry.Confirmation card = awaitCard();

        assertThat(running).isNotDone();
        assertThat(notes.writes).hasValue(0);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).containsExactly("title");
        assertThat(card.changes().get(0).from()).isEqualTo("old");
        assertThat(card.changes().get(0).to()).isEqualTo("new");

        assertThat(relay.decide(card.id(), Decision.REJECT, "root").accepted()).isTrue();
        JsonNode result = json(running.get(10, TimeUnit.SECONDS));

        assertThat(result.path("error").path("code").asText()).isEqualTo("CONFIRMATION_REJECTED");
        assertThat(notes.writes).hasValue(0);
        assertThat(notes.stored.get("title")).isEqualTo("old");
    }

    @Test
    void anApprovedCardWritesOnceAsThePersonWhoStartedTheTurn() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        Entry.Confirmation card = awaitCard();

        assertThat(relay.decide(card.id(), Decision.APPROVE, "root").accepted()).isTrue();
        JsonNode result = json(running.get(10, TimeUnit.SECONDS));

        assertThat(result.path("success").asBoolean()).isTrue();
        assertThat(notes.writes).hasValue(1);
        assertThat(notes.writtenBy).containsExactly("root");
        assertThat(notes.stored.get("title")).isEqualTo("new");
    }

    @Test
    void aPersonOtherThanTheOneWhoStartedTheTurnCannotPressTheCard() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        Entry.Confirmation card = awaitCard();

        assertThat(relay.decide(card.id(), Decision.APPROVE, "reader").accepted()).isFalse();
        assertThat(running).isNotDone();
        assertThat(notes.writes).hasValue(0);
        relay.decide(card.id(), Decision.REJECT, "root");
        running.get(10, TimeUnit.SECONDS);
    }

    // ===== 사람이 카드에서 고친 값 =====

    private DecisionResult approve(Entry.Confirmation card, Map<String, Object> content) {
        return relay.decide(card.id(), Decision.APPROVE, "root", CardSecrets.NONE, content);
    }

    @Test
    void whatThePersonChangesOnTheCardIsWhatIsWrittenRecordedAndTold() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        Entry.Confirmation card = awaitCard();
        assertThat(card.changes().get(0).edit()).containsEntry("type", "string").containsEntry("default", "new");

        assertThat(approve(card, Map.of("title", "mine")).accepted()).isTrue();
        JsonNode result = json(running.get(10, TimeUnit.SECONDS));

        assertThat(notes.stored.get("title")).isEqualTo("mine");
        assertThat(result.path("data").path("changedByPerson").path("title").asText()).isEqualTo("mine");
        assertThat(audit).anyMatch(a -> a.action() == AuditEntry.Action.CONFIRMATION_APPROVED && "EDITED".equals(a.code()));
    }

    @Test
    void aChangedValueIsRefusedByTheSameChecksAndTheCardGoesOnWaiting() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new", "token", SettingEdit.SECRET_MARKER)));
        Entry.Confirmation card = awaitCard();
        assertThat(card.changes()).filteredOn(c -> "token".equals(c.target())).singleElement()
                .extracting(Entry.Confirmation.Change::edit).isNull();
        CardSecrets typed = new CardSecrets(new HashMap<>(Map.of("token", SECRET)));

        for (Map<String, Object> given : List.<Map<String, Object>>of(Map.of("title", "bad"), Map.of("title", 3),
                Map.of("title", SECRET), Map.of("token", "x"), Map.of("other", "x"))) {
            DecisionResult refused = relay.decide(card.id(), Decision.APPROVE, "root", typed, given);
            assertThat(refused.code()).as("%s", given).isEqualTo("confirmation.valueRefused");
            assertThat(refused.said()).doesNotContain(SECRET);
        }
        assertThat(running).isNotDone();
        assertThat(notes.writes).hasValue(0);
        relay.decide(card.id(), Decision.REJECT, "root");
        assertThat(running.get(10, TimeUnit.SECONDS)).doesNotContain(SECRET);
    }

    @Test
    void aChangedValueThatBringsAWarningTheCardDidNotShowIsTakenOnlyAfterItWasRead() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        Entry.Confirmation card = awaitCard();

        DecisionResult first = approve(card, Map.of("title", "loud"));
        assertThat(first.code()).isEqualTo("confirmation.readAgain");
        assertThat(first.said()).isEqualTo("Everyone hears it.");
        assertThat(notes.writes).hasValue(0);

        assertThat(approve(card, Map.of("title", "loud")).accepted()).isTrue();
        running.get(10, TimeUnit.SECONDS);
        assertThat(notes.stored.get("title")).isEqualTo("loud");
    }

    @Test
    void aChangedValueThatChangesAnotherRowOfTheCardIsTakenOnlyAfterItWasRead() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        Entry.Confirmation card = awaitCard();

        DecisionResult first = approve(card, Map.of("title", "shared"));
        assertThat(first.code()).isEqualTo("confirmation.readAgain");
        assertThat(first.said()).isEqualTo("Who can read it: everyone");
        assertThat(notes.writes).hasValue(0);

        assertThat(approve(card, Map.of("title", "shared")).accepted()).isTrue();
        running.get(10, TimeUnit.SECONDS);
        assertThat(notes.stored.get("title")).isEqualTo("shared");
    }

    // ===== 역할 =====

    @Test
    void aPersonWhoseRolesDoNotOpenTheAreaIsRefusedWithNoCard() throws Exception {
        JsonNode result = json(edit("reader").execute(control, "call-1", "EditSettings",
                args("area", "notes", "op", "set", "values", args("title", "new"))));

        assertThat(result.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(aCardWasPutUp()).isFalse();
        assertThat(notes.writes).hasValue(0);
        assertThat(refusedGates()).containsExactly("reader role:SYSTEM_ADMIN NOT_HELD");
    }

    @Test
    void anAreaClosedForAnotherReasonThanTheRoleLeavesNoRefusedGate() {
        notes.closedBecause = "it is off";

        edit("reader").execute(control, "call-1", "EditSettings", args("area", "notes", "op", "set", "values",
                args("title", "new")));
        read("stranger").execute(control, "c", "ReadSettings", args("area", "notes"));

        assertThat(refusedGates()).isEmpty();
    }

    @Test
    void rolesAreLookedAtAgainWhenTheCardIsPressed() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("title", "new")));
        Entry.Confirmation card = awaitCard();
        notes.mayEdit.remove("root");

        relay.decide(card.id(), Decision.APPROVE, "root");
        JsonNode result = json(running.get(10, TimeUnit.SECONDS));

        assertThat(result.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(notes.writes).hasValue(0);
        assertThat(refusedGates()).containsExactly("root role:SYSTEM_ADMIN NOT_HELD");
    }

    @Test
    void theReadListsOnlyWhatThePersonMayReadAndRefusesTheRest() throws Exception {
        JsonNode listed = json(read("reader").execute(control, "c", "ReadSettings", args()));
        assertThat(listed.path("data").path("areas")).hasSize(1);
        assertThat(listed.path("data").path("areas").get(0).path("editable").asBoolean()).isFalse();
        assertThat(refusedGates()).as("listing is no attempt").isEmpty();

        JsonNode refused = json(read("stranger").execute(control, "c", "ReadSettings", args("area", "notes")));
        assertThat(refused.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(refusedGates()).containsExactly("stranger role:SYSTEM_ADMIN NOT_HELD");
        assertThat(new SettingAreas(List.of(notes)).offers(SettingBundle.SETTINGS, "stranger")).isFalse();
        assertThat(new SettingAreas(List.of(notes)).offers(SettingBundle.SETTINGS, "reader")).isTrue();
    }

    // ===== 비밀 =====

    @Test
    void aSecretIsTypedIntoTheCardAndReachesTheWriteAndNothingElse() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("token", Map.of("secret", true))));
        Entry.Confirmation card = awaitCard();
        assertThat(card.secretFields()).containsExactly("token");

        // the card does not take an approval until its secret input is filled
        DecisionResult empty = relay.decide(card.id(), Decision.APPROVE, "root", CardSecrets.NONE);
        assertThat(empty.accepted()).isFalse();
        assertThat(empty.code()).isEqualTo("confirmation.secretsMissing");
        assertThat(running).isNotDone();
        assertThat(notes.writes).hasValue(0);

        assertThat(relay.decide(card.id(), Decision.APPROVE, "root", new CardSecrets(Map.of("token", SECRET)))
                .accepted()).isTrue();
        String result = running.get(10, TimeUnit.SECONDS);

        assertThat(notes.lastSecret).isEqualTo(SECRET);
        assertThat(result).doesNotContain(SECRET);
        assertThat(events.toString()).doesNotContain(SECRET);
        assertThat(audit.toString()).doesNotContain(SECRET);
        assertThat(read("root").execute(control, "c", "ReadSettings", args("area", "notes")))
                .doesNotContain(SECRET).contains("tokenStored");
    }

    @Test
    void aRejectedCardWithASecretInputKeepsTheSecretOutOfTheWrite() throws Exception {
        CompletableFuture<String> running = start(edit("root"), args("area", "notes", "op", "set",
                "values", args("token", Map.of("secret", true))));
        Entry.Confirmation card = awaitCard();

        relay.decide(card.id(), Decision.REJECT, "root", new CardSecrets(Map.of("token", SECRET)));
        JsonNode result = json(running.get(10, TimeUnit.SECONDS));

        assertThat(result.path("error").path("code").asText()).isEqualTo("CONFIRMATION_REJECTED");
        assertThat(notes.lastSecret).isNull();
        assertThat(notes.writes).hasValue(0);
    }

    @Test
    void aSecretTypedIntoTheToolArgumentsIsRefusedAndNoCardIsPutUp() throws Exception {
        String result = edit("root").execute(control, "call-1", "EditSettings",
                args("area", "notes", "op", "set", "values", args("token", SECRET)));

        assertThat(json(result).path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(result).doesNotContain(SECRET);
        assertThat(aCardWasPutUp()).isFalse();
        assertThat(notes.writes).hasValue(0);
    }

    @Test
    void aValueThatLooksLikeASecretInAFieldNotDeclaredSecretIsNotTaken() throws Exception {
        String result = edit("root").execute(control, "call-1", "EditSettings",
                args("area", "notes", "op", "set", "values", args("title", SECRET)));

        assertThat(json(result).path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(result).doesNotContain(SECRET);
        assertThat(aCardWasPutUp()).isFalse();
        assertThat(notes.stored.get("title")).isEqualTo("old");
    }

    // ===== 그 밖 =====

    @Test
    void aTestRunsWithoutACardAndWritesNothing() throws Exception {
        JsonNode result = json(edit("root").execute(control, "call-1", "EditSettings",
                args("area", "notes", "op", "test")));

        assertThat(result.path("success").asBoolean()).isTrue();
        assertThat(aCardWasPutUp()).isFalse();
        assertThat(notes.writes).hasValue(0);
    }

    @Test
    void anEditThatChangesNothingIsRefusedWithoutACard() throws Exception {
        JsonNode result = json(edit("root").execute(control, "call-1", "EditSettings",
                args("area", "notes", "op", "set", "values", args("title", "old"))));

        assertThat(result.path("error").path("code").asText()).isEqualTo("NO_OP_EDIT");
        assertThat(aCardWasPutUp()).isFalse();
    }

    @Test
    void anOpTheAreaDoesNotTakeAndAFieldItDoesNotDeclareAreRefused() throws Exception {
        assertThat(json(edit("root").execute(control, "c", "EditSettings", args("area", "notes", "op", "delete")))
                .path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(json(edit("root").execute(control, "c", "EditSettings",
                args("area", "notes", "op", "set", "values", args("nope", "x"))))
                .path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(aCardWasPutUp()).isFalse();
    }

    @Test
    void noPersonInTheTurnWritesNothing() throws Exception {
        JsonNode result = json(edit(null).execute(control, "call-1", "EditSettings",
                args("area", "notes", "op", "set", "values", args("title", "new"))));

        assertThat(result.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(notes.writes).hasValue(0);
    }
}
