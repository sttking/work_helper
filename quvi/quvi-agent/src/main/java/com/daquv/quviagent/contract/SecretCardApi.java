package com.daquv.quviagent.contract;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The page a confirmation card that takes or shows a secret opens as, at {@code /api/secret-cards}: {@code GET ?card=&server=} reads the
 * card, {@code POST /apply} presses Apply, {@code POST /cancel} presses Cancel ({@code {}} answers). {@code card} is the
 * link token as the data server signed it, {@code server} the registered name of that server (absent on a link another MCP
 * client opened: the first data server). A secret the person typed travels only in the apply request, and a secret the
 * apply issued only in its answer — neither is kept, logged or audited here, so no type below prints one.
 */
public final class SecretCardApi {

    private SecretCardApi() {
    }

    /** The card as the data server draws it, until {@code expiresAt} (epoch ms), and whether it was already answered. */
    @WireRecord
    public record SecretCardView(JsonNode card, Long expiresAt, Boolean answered) {
    }

    /** {@code secrets}: field name to the value the person typed; absent for a card with no secret field. */
    @WireRecord
    public record SecretCardApplyRequest(String card, Map<String, String> secrets, String server) {

        public SecretCardApplyRequest {
            secrets = secrets == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(secrets));
        }

        // The record's own toString would print every value.
        @Override
        public String toString() {
            return "SecretCardApplyRequest[card=" + (card == null ? 0 : card.length()) + " chars, secrets="
                    + (secrets == null ? "none" : secrets.keySet()) + "]";
        }
    }

    /** {@code issued}: the secrets the apply issued, shown to the person this once; absent when it issued none. */
    @WireRecord
    public record SecretCardApplied(JsonNode result, JsonNode issued) {

        @Override
        public String toString() {
            return "SecretCardApplied[issued=" + (issued == null ? "none" : "kept out") + "]";
        }
    }

    @WireRecord
    public record SecretCardCancelRequest(String card, String server) {

        @Override
        public String toString() {
            return "SecretCardCancelRequest[card=" + (card == null ? 0 : card.length()) + " chars]";
        }
    }
}
