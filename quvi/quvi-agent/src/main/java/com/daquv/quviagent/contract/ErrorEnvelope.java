package com.daquv.quviagent.contract;

import com.fasterxml.jackson.databind.JsonNode;

/** The screen text follows {@code code} (a dotted open string); {@code message} is for logs. */
@WireRecord
public record ErrorEnvelope(String code, String message, Boolean retryable, JsonNode details) {
}
