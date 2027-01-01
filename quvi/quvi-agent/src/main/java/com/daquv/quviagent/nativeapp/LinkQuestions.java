package com.daquv.quviagent.nativeapp;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The questions one link puts to the person at the app — {@code hostkey_confirm} answered by {@code hostkey_answer}, {@code prompt}
 * by {@code prompt_answer} — and what is asked of the app itself, {@code asks} answered by {@code asks_told}; matched by a random id.
 *
 * <p>Contract: an answer that comes after its wait ran out, or names no question waiting, is dropped. When the link ends every
 * waiting question is answered "no".
 */
final class LinkQuestions {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final WebSocketSession session;
    private final long waitMs;
    private final Map<String, CompletableFuture<JsonNode>> waiting = new ConcurrentHashMap<>();
    private volatile boolean ended;

    LinkQuestions(WebSocketSession session, long waitMs) {
        this.session = session;
        this.waitMs = waitMs;
    }

    boolean confirmHostKey(String domain, String host, String fingerprint) throws AppLink.WaitExpired, InterruptedException {
        String id = newId();
        ObjectNode m = JsonMappers.DEFAULT.createObjectNode().put("type", "hostkey_confirm").put("id", id).put("domain", domain)
                .put("host", host).put("fingerprint", fingerprint);
        JsonNode a = ask(id, m, Words.say("link.hostKeyAnswer", "host", host));
        return a != null && a.path("accept").asBoolean(false);
    }

    Optional<List<String>> prompt(String domain, String title, List<AppLink.Prompt> prompts) throws AppLink.WaitExpired, InterruptedException {
        String id = newId();
        ObjectNode m = JsonMappers.DEFAULT.createObjectNode().put("type", "prompt").put("id", id).put("domain", domain).put("title", title);
        ArrayNode list = m.putArray("prompts");
        prompts.forEach(p -> list.addObject().put("text", p.text()).put("echo", p.echo()));
        JsonNode a = ask(id, m, Words.say("link.promptAnswer"));
        if (a == null || a.path("answers").size() != prompts.size()) {
            return Optional.empty();
        }
        List<String> answers = new ArrayList<>();
        a.path("answers").forEach(v -> answers.add(v.asText()));
        return Optional.of(answers);
    }

    /**
     * @param names   the names of the PC may be told
     * @param without it is read for an agent the deployment hides them from
     * @return what the app answers of its own windows; null when it does not in {@code waitMs} or the link ended
     */
    JsonNode asks(AppAsks.Ask ask, boolean names, boolean without, long waitMs) {
        String id = newId();
        ObjectNode m = JsonMappers.DEFAULT.createObjectNode().put("type", "asks").put("id", id).put("what", ask.what());
        if (ask.window() != null) {
            m.put("window", ask.window());
        }
        m.put("button", ask.button()).put("text", ask.text()).put("names", names).put("agent", without);
        try {
            return ask(id, m, waitMs);
        } catch (TimeoutException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** An answer to one of these questions — false when the message is not one. */
    boolean handle(JsonNode message) {
        String type = message.path("type").asText("");
        if (!"hostkey_answer".equals(type) && !"prompt_answer".equals(type) && !"asks_told".equals(type)) {
            return false;
        }
        JsonNode id = message.path("id");
        boolean wellFormed = id.isTextual() && switch (type) {
            case "hostkey_answer" -> message.path("accept").isBoolean();
            case "prompt_answer" -> allText(message.path("answers"));
            default -> true;
        };
        if (wellFormed) {
            CompletableFuture<JsonNode> question = waiting.remove(id.asText());
            if (question != null) {
                question.complete(message);
            }
        }
        return true;
    }

    void ended() {
        ended = true;
        waiting.values().forEach(q -> q.complete(null));
        waiting.clear();
    }

    // The answer, or null when the link ended; the wait ran out is the person's words.
    private JsonNode ask(String id, ObjectNode message, String what) throws AppLink.WaitExpired, InterruptedException {
        try {
            return ask(id, message, waitMs);
        } catch (TimeoutException e) {
            throw new AppLink.WaitExpired(Words.say("link.answerLate", "what", what, "minutes", waitMs / 60_000));
        }
    }

    private JsonNode ask(String id, ObjectNode message, long waitMs) throws TimeoutException, InterruptedException {
        if (ended) {
            return null;
        }
        CompletableFuture<JsonNode> answer = new CompletableFuture<>();
        waiting.put(id, answer);
        try {
            session.sendMessage(new TextMessage(message.toString()));
        } catch (IOException | RuntimeException e) {
            waiting.remove(id);
            return null;
        }
        try {
            return answer.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            return null;
        } finally {
            waiting.remove(id);
        }
    }

    private static boolean allText(JsonNode answers) {
        if (!answers.isArray()) {
            return false;
        }
        for (JsonNode a : answers) {
            if (!a.isTextual()) {
                return false;
            }
        }
        return true;
    }

    private static String newId() {
        byte[] b = new byte[8];
        RANDOM.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }
}
