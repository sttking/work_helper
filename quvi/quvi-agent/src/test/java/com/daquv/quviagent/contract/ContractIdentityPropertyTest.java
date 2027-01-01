package com.daquv.quviagent.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quviagent.contract.Contracts.Fixture;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Purpose: property — the payload fixtures have <b>no property that looks like an identity</b>.
 *
 * <p>A body is something the model's output can change; who the caller is comes only from the transport token. Once an
 * identity field is in a payload it is an external contract and hard to take back.
 * {@code identity.claims} is the token itself and is left out.
 */
class ContractIdentityPropertyTest {

    private static final List<String> IDENTITY_LIKE =
            List.of("user", "sender", "email", "actor", "principal", "subject", "identity", "owner");

    @Test
    void noPayloadFixtureHasAnIdentityLikeProperty() {
        List<String> seen = new ArrayList<>();
        List<String> offending = new ArrayList<>();
        for (Fixture f : Contracts.fixtures()) {
            if (!f.key().equals("identity.claims")) {
                collect(f.json(), f.path().getFileName().toString(), seen, offending);
            }
        }
        Contracts.streamEvents().forEach(e -> collect(e, "stream/basic-workflow.ndjson", seen, offending));
        Contracts.streamEvents("two-people.ndjson").forEach(e -> collect(e, "stream/two-people.ndjson", seen, offending));
        assertThat(seen).as("the scan reads properties at all").contains("clientRequestId", "questionId", "workflowId");
        assertThat(offending).isEmpty();
    }

    private static void collect(JsonNode node, String where, List<String> seen, List<String> offending) {
        if (node.isObject()) {
            node.fieldNames().forEachRemaining(name -> {
                seen.add(name);
                String lower = name.toLowerCase(Locale.ROOT);
                if (IDENTITY_LIKE.stream().anyMatch(lower::contains)) {
                    offending.add(where + "#" + name);
                }
            });
        }
        node.elements().forEachRemaining(child -> collect(child, where, seen, offending));
    }
}
