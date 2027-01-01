package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.daquv.quviagent.sandbox.SandboxAddresses;
import com.daquv.quviagent.sandbox.SandboxUnavailableException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * boundary — what a service outside the sandbox VM may ask quring-agent about a container's address: under the shared key, the
 * conversation of the running container holding it, 404 when none does, and nothing else. The key and the closed-when-unset rule
 * are the owner lookup's.
 *
 * Rule: SBX-C5
 */
class SandboxAddressControllerTest {

    private static final String KEY = "the-lookup-key";

    private final Map<String, String> running = new HashMap<>();
    private final ObjectMapper json = new ObjectMapper();
    private boolean down;

    private SandboxAddresses addresses() {
        return address -> {
            if (down) {
                throw new SandboxUnavailableException("the sandbox runtime does not answer");
            }
            return Optional.ofNullable(running.get(address));
        };
    }

    private SandboxAddressController door(String key, SandboxAddresses present) {
        ObjectProvider<SandboxAddresses> provider = new ObjectProvider<>() {
            @Override
            public SandboxAddresses getObject() {
                return present;
            }

            @Override
            public SandboxAddresses getIfAvailable() {
                return present;
            }
        };
        return new SandboxAddressController(provider, new InternalDoorKey(key));
    }

    private SandboxAddressController door(String key) {
        return door(key, addresses());
    }

    @Test
    void theAddressOfARunningContainerAnswersItsConversationAndNothingElse() {
        running.put("10.9.0.4", "s1");

        ResponseEntity<?> answer = door(KEY).find("Bearer " + KEY, "10.9.0.4");

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json.valueToTree(answer.getBody());
        assertThat(body.fieldNames()).toIterable().containsExactly("conversation");
        assertThat(body.path("conversation").asText()).isEqualTo("s1");
        assertThat(answer.getHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    void anAddressNoRunningContainerHoldsIs404() {
        running.put("10.9.0.4", "s1");

        assertThat(door(KEY).find("Bearer " + KEY, "10.9.0.5").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aMissingOrWrongKeyIs401AndLearnsNothingAboutTheAddress() {
        running.put("10.9.0.4", "s1");
        SandboxAddressController door = door(KEY);

        for (String given : new String[] {null, "", "Bearer other", KEY}) {
            ResponseEntity<?> answer = door.find(given, "10.9.0.4");
            assertThat(answer.getStatusCode()).as("[%s]", given).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(String.valueOf(answer.getBody())).doesNotContain("s1");
        }
        assertThat(door.find("Bearer other", "10.9.0.99").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void withNoKeySetThePathDoesNotExist() {
        running.put("10.9.0.4", "s1");

        for (String key : new String[] {"", "  ", null}) {
            assertThat(door(key).find("Bearer anything", "10.9.0.4").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(door(key).find(null, null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void aDeploymentWithoutContainersHasNoSandboxToFind() {
        assertThat(door(KEY, null).find("Bearer " + KEY, "10.9.0.4").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void whatIsNotAnAddressIsRefusedBeforeDockerIsAsked() {
        running.put("10.9.0.4", "s1");

        for (String text : new String[] {null, "", "host.example", "be.ef", "10.9.0", "10.9.0.4.5", "999.1.1.1", "s1", "::g"}) {
            assertThat(door(KEY).find("Bearer " + KEY, text).getStatusCode()).as("[%s]", text)
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void aRuntimeThatDoesNotAnswerIs503NotANotFound() {
        down = true;

        ResponseEntity<?> answer = door(KEY).find("Bearer " + KEY, "10.9.0.4");

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }
}
