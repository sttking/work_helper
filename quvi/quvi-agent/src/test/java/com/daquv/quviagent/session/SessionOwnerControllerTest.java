package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.daquv.quviagent.store.SessionMergeBlocks;
import com.daquv.quviagent.store.SessionOwners;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — what a service a deployer attached beside quring may ask about a sandbox container's conversation: who asked
 * for the turn now running (between turns, whose work is left in the sandbox) and whether it can still run a turn, under a shared key, and nothing else. A missing conversation and a deleted one are
 * told apart, a closed one answers {@code active:false}, no key set means no such path, and the answer carries no personal
 * data beyond the owner's email and never the key.
 *
 * Rule: SBX-C5
 */
class SessionOwnerControllerTest {

    private static final String KEY = "the-lookup-key";

    private final Map<String, SessionOwners.Standing> held = new HashMap<>();
    private final Map<String, String> leftBehind = new HashMap<>();
    private final ObjectMapper json = new ObjectMapper();

    private final SessionMergeBlocks mergeBlocks = mock(SessionMergeBlocks.class);

    private SessionOwnerController door(String key) {
        return new SessionOwnerController(id -> Optional.ofNullable(held.get(id)), new InternalDoorKey(key),
                mergeBlocks, id -> Optional.ofNullable(leftBehind.get(id)));
    }

    private JsonNode body(ResponseEntity<?> answer) {
        return json.valueToTree(answer.getBody());
    }

    @Test
    void anOpenConversationAnswersItsOwnersEmailAndActive() {
        held.put("s1", new SessionOwners.Standing("user1@example.com", "user1@example.com", SessionOwners.State.ACTIVE));

        ResponseEntity<?> answer = door(KEY).lookup("Bearer " + KEY, "s1");

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(body(answer).path("active").asBoolean()).isTrue();
        assertThat(body(answer).path("owner").path("email").asText()).isEqualTo("user1@example.com");
    }

    @Test
    void aClosedConversationAnswersInactiveAndNamesNoOne() {
        held.put("s1", new SessionOwners.Standing("user1@example.com", null, SessionOwners.State.ENDED));

        ResponseEntity<?> answer = door(KEY).lookup("Bearer " + KEY, "s1");

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(body(answer).path("active").asBoolean(true)).isFalse();
        assertThat(body(answer).path("owner").path("email").isNull()).isTrue();
    }

    @Test
    void theOwnerFieldNamesWhoStartedTheRunningTurnNotWhoMadeTheConversation() {
        held.put("s1", new SessionOwners.Standing("user1@example.com", "user2@example.com", SessionOwners.State.ACTIVE));
        held.put("idle", new SessionOwners.Standing("user1@example.com", null, SessionOwners.State.ACTIVE));

        assertThat(body(door(KEY).lookup("Bearer " + KEY, "s1")).path("owner").path("email").asText())
                .isEqualTo("user2@example.com");
        JsonNode idle = body(door(KEY).lookup("Bearer " + KEY, "idle"));
        assertThat(idle.path("active").asBoolean()).isTrue();
        assertThat(idle.path("owner").path("email").isNull()).as("no turn runs and nobody left work behind").isTrue();
    }

    @Test
    void betweenTurnsTheOwnerIsWhoLeftWorkBehindAndAnEndedConversationStillNamesNoOne() {
        held.put("idle", new SessionOwners.Standing("user1@example.com", null, SessionOwners.State.ACTIVE));
        held.put("ended", new SessionOwners.Standing("user1@example.com", null, SessionOwners.State.ENDED));
        held.put("running", new SessionOwners.Standing("user1@example.com", "user1@example.com", SessionOwners.State.ACTIVE));
        for (String id : held.keySet()) {
            leftBehind.put(id, "user2@example.com");
        }

        assertThat(body(door(KEY).lookup("Bearer " + KEY, "idle")).path("owner").path("email").asText())
                .isEqualTo("user2@example.com");
        assertThat(body(door(KEY).lookup("Bearer " + KEY, "ended")).path("owner").path("email").isNull()).isTrue();
        assertThat(body(door(KEY).lookup("Bearer " + KEY, "running")).path("owner").path("email").asText())
                .as("a running turn's person comes first").isEqualTo("user1@example.com");
    }

    @Test
    void aMissingConversationIs404AndADeletedOneIs410() {
        held.put("gone", new SessionOwners.Standing("user1@example.com", "user1@example.com", SessionOwners.State.DELETED));

        assertThat(door(KEY).lookup("Bearer " + KEY, "nope").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<?> deleted = door(KEY).lookup("Bearer " + KEY, "gone");
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(String.valueOf(deleted.getBody())).doesNotContain("user1@example.com");
    }

    @Test
    void aMissingOrWrongKeyIs401AndTellsNothingAboutTheConversation() {
        held.put("s1", new SessionOwners.Standing("user1@example.com", "user1@example.com", SessionOwners.State.ACTIVE));
        SessionOwnerController door = door(KEY);

        for (String given : new String[] {null, "", "Bearer ", "Bearer other", KEY, "Basic " + KEY}) {
            ResponseEntity<?> answer = door.lookup(given, "s1");
            assertThat(answer.getStatusCode()).as("[%s]", given).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(String.valueOf(answer.getBody())).doesNotContain("user1@example.com");
        }
        assertThat(door.lookup("Bearer other", "nope").getStatusCode())
                .as("a wrong key learns no more about a missing conversation").isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void withNoKeySetThePathDoesNotExistWhateverIsSent() {
        held.put("s1", new SessionOwners.Standing("user1@example.com", "user1@example.com", SessionOwners.State.ACTIVE));

        for (String key : new String[] {"", "   ", null}) {
            assertThat(door(key).lookup("Bearer anything", "s1").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(door(key).lookup("Bearer ", "s1").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(door(key).lookup(null, "s1").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void theAnswerCarriesOnlyActiveTheOwnersEmailAndTheMergeBlock() {
        held.put("s1", new SessionOwners.Standing("user1@example.com", "user1@example.com", SessionOwners.State.ACTIVE));

        JsonNode answer = body(door(KEY).lookup("Bearer " + KEY, "s1"));

        assertThat(answer.fieldNames()).toIterable().containsExactlyInAnyOrder("active", "owner", "mergeBlocked");
        assertThat(answer.path("mergeBlocked").asBoolean(true)).as("off unless turned on").isFalse();
        when(mergeBlocks.isOn("s1")).thenReturn(true);
        assertThat(body(door(KEY).lookup("Bearer " + KEY, "s1")).path("mergeBlocked").asBoolean()).isTrue();
        assertThat(answer.path("owner").fieldNames()).toIterable().containsExactly("email");
        assertThat(answer.toString()).doesNotContain(KEY);
    }

    @Test
    void anOwnerWhoseKeyIsNotAnEmailAnswersNoEmailInsteadOfTheKey() {
        held.put("s1", new SessionOwners.Standing("local-admin", "local-admin", SessionOwners.State.ACTIVE));
        held.put("s2", new SessionOwners.Standing(null, null, SessionOwners.State.ACTIVE));

        for (String id : new String[] {"s1", "s2"}) {
            JsonNode answer = body(door(KEY).lookup("Bearer " + KEY, id));
            assertThat(answer.path("active").asBoolean()).isTrue();
            assertThat(answer.path("owner").path("email").isNull()).as(id).isTrue();
        }
    }

    @Test
    void anAnswerIsNeverCached() {
        held.put("s1", new SessionOwners.Standing("user1@example.com", "user1@example.com", SessionOwners.State.ACTIVE));

        assertThat(door(KEY).lookup("Bearer " + KEY, "s1").getHeaders().getCacheControl()).contains("no-store");
        assertThat(door(KEY).lookup("Bearer other", "s1").getHeaders().getCacheControl()).contains("no-store");
    }
}
