package com.daquv.quviagent.nativeapp;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.atrest.SignedPayloads;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * What a conversation's sandbox shows to ask for a connection through the person's PC: a signed value that names the conversation and
 * nothing else. It never expires on its own — the container carries it as long as it lives — and grants nothing by itself: each
 * connection is judged when it is asked for (the switch, the address, the person's app).
 */
@Component
public class NetRelayToken {

    static final String PURPOSE = "qnt";

    private final SignedPayloads signed;

    NetRelayToken(SignedPayloads signed) {
        this.signed = signed;
    }

    public String of(String sessionId) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("s", sessionId);
        return signed.sign(PURPOSE, body, 0);
    }

    /** The conversation the token names, or empty for anything that is not one of ours. */
    Optional<String> sessionOf(String token) {
        return signed.verify(PURPOSE, token).map(b -> b.path("s").asText("")).filter(s -> !s.isBlank());
    }
}
