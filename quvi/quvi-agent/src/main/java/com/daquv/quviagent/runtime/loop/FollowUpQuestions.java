package com.daquv.quviagent.runtime.loop;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/** 끝난 답 뒤에 사람이 이어 물을 만한 질문 — 어느 오케스트레이터의 턴이든 등록한 모델의 LLM 한 번으로 짓는다. */
@Slf4j
public final class FollowUpQuestions {

    private static final String PROMPT = resource("/prompts/nativeloop.follow-ups.prompt");
    private static final int INPUT_CHARS = 4_000;
    private static final int MAX_CHARS = 200;
    private static final int MAX_QUESTIONS = 3;
    private static final int MAX_TOKENS = 400;
    private static final long TIMEOUT_MS = 10_000;

    public static final int MAX_STYLE_SAMPLES = 6;
    public static final int MAX_STYLE_SAMPLE_CHARS = 150;

    private static final List<String> AUTOMATED_PREFIXES = List.of(
            "[Added by the app",
            "The system says:",
            "This turn was opened by the Conversation Trigger \"",
            "에이전트가 맡긴 작업입니다.",
            "Your agent handed over this work.",
            "기본 채팅에서 맡긴 작업입니다.",
            "Your default chat handed over this work.",
            "에이전트가 전한 말입니다.",
            "Your agent sent this.",
            "기본 채팅이 전한 말입니다.",
            "Your default chat sent this.",
            "에이전트가 대신 답함 — ",
            "Answered by your agent — ",
            "기본 채팅이 답함 — ",
            "Answered by the default chat — "
    );

    private static final Pattern REPORT_OR_WAITED_HEAD = Pattern.compile(
            "^(?:맡긴 작업에서 온 소식 \\d+건입니다\\.|"
                    + "\\d+ updates? from handed-over work\\.|"
                    + "이 대화가 기다리던 일의 소식 \\d+건입니다\\.|"
                    + "\\d+ updates? on what this conversation waited for\\.).*");

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private FollowUpQuestions() {
    }

    /**
     * 던지지 않고 다시 부르지 않는다 — 보조라 실패하면 빈 목록이다. 부르는 스레드를 답이 올 때까지(한도 안에서) 잡는다.
     *
     * @param language 사람의 화면 언어({@code ko}·{@code en}). 모르면 null
     * @param cacheKey provider cache 의 키. 없으면 null
     */
    public static List<String> ask(Supplier<LlmClient> llm, String asked, String answer, String language, String cacheKey,
                                   String workflowId) {
        return ask(llm, asked, answer, List.of(), language, cacheKey, workflowId, WorkflowRecorder.NONE);
    }

    /**
     * 던지지 않고 다시 부르지 않는다 — 보조라 실패하면 빈 목록이다. 부르는 스레드를 답이 올 때까지(한도 안에서) 잡는다.
     *
     * @param styleSamples 사람이 최근에 직접 쓴 말투 참고 샘플(없으면 빈 목록·null)
     * @param language     사람의 화면 언어({@code ko}·{@code en}). 모르면 null
     * @param cacheKey     provider cache 의 키. 없으면 null
     * @param recorder     이 호출이 남는 턴의 기록
     */
    public static List<String> ask(Supplier<LlmClient> llm, String asked, String answer, List<String> styleSamples,
                                   String language, String cacheKey, String workflowId, WorkflowRecorder recorder) {
        try {
            String user = buildUserMessage(asked, answer, styleSamples, language);
            LlmRequest request = LlmRequest.builder().systemPrompt(PROMPT)
                    .messages(new ArrayList<>(List.of(LlmMessage.user(user))))
                    .maxTokens(MAX_TOKENS).cacheKey(cacheKey).build();
            LlmClient client = llm.get();
            LlmResponse response;
            try {
                response = client.callLLM("followUps", request, null, workflowId).get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                SupportCalls.failed(recorder, WorkflowRecorder.FOLLOW_UPS_CALL_NODE, client, request, e);
                throw e;
            }
            SupportCalls.answered(recorder, WorkflowRecorder.FOLLOW_UPS_CALL_NODE, client, request, response);
            return parse(response == null ? null : response.getContent());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception e) {
            log.info("follow-up questions skipped for {}: {}", workflowId, e.toString());
            return List.of();
        }
    }

    /**
     * 대화의 사용자 메시지 목록(오래된 것 → 최신 순)에서 사람이 직접 입력한 최근 말투 샘플을 최대 {@value #MAX_STYLE_SAMPLES}개 추출한다.
     * 시스템 메시지, 작업창 소식(report/brief/relayed/waited), 트리거 첫 메시지, 보이스 래핑 메시지는 제외한다.
     */
    public static List<String> extractStyleSamples(List<String> rawUserMessages) {
        if (rawUserMessages == null || rawUserMessages.isEmpty()) {
            return List.of();
        }
        Set<String> picked = new LinkedHashSet<>();
        for (int i = rawUserMessages.size() - 1; i >= 0 && picked.size() < MAX_STYLE_SAMPLES; i--) {
            String raw = rawUserMessages.get(i);
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String stripped = AttachedNote.read(raw).text().strip();
            if (stripped.isEmpty() || isAutomatedMessage(stripped)) {
                continue;
            }
            String singleLine = WHITESPACE.matcher(stripped).replaceAll(" ").strip();
            if (singleLine.isEmpty()) {
                continue;
            }
            String clipped = singleLine.length() <= MAX_STYLE_SAMPLE_CHARS
                    ? singleLine
                    : singleLine.substring(0, MAX_STYLE_SAMPLE_CHARS) + "…";
            picked.add(clipped);
        }
        List<String> chronological = new ArrayList<>(picked);
        Collections.reverse(chronological);
        return List.copyOf(chronological);
    }

    static boolean isAutomatedMessage(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        for (String prefix : AUTOMATED_PREFIXES) {
            if (text.startsWith(prefix)) {
                return true;
            }
        }
        String firstLine = text.lines().findFirst().orElse("");
        if (REPORT_OR_WAITED_HEAD.matcher(firstLine).matches()) {
            return true;
        }
        return text.contains("<session-data>") || text.contains("<outside-data>")
                || text.contains("[보이스로 한 부탁]") || text.contains("[Asked by voice]");
    }

    static String buildUserMessage(String asked, String answer, List<String> styleSamples, String language) {
        StringBuilder user = new StringBuilder("The person asked:\n").append(head(asked))
                .append("\n\nThe answer:\n").append(head(answer));
        List<String> samples = extractStyleSamples(styleSamples);
        if (!samples.isEmpty()) {
            user.append("\n\nRecent style samples typed by this person (match ONLY their tone, formality, sentence "
                    + "endings, length, and punctuation; NEVER copy or reuse their topics or content):");
            for (String sample : samples) {
                user.append("\n- ").append(sample);
            }
        }
        String name = Words.nameOf(language);
        if (name != null) {
            user.append("\n\nThe person's screen language is ").append(name)
                    .append(" — use it when you cannot tell which language they write in.");
        }
        return user.toString();
    }

    private static String head(String text) {
        String t = text.strip();
        return t.length() <= INPUT_CHARS ? t : t.substring(0, INPUT_CHARS) + "…";
    }

    // 모델이 감싼 글(코드 블록 등)에서 첫 배열을 읽는다. 글자가 아닌 것·빈 것·너무 긴 것은 버린다.
    static List<String> parse(String content) {
        if (content == null) {
            return List.of();
        }
        int start = content.indexOf('[');
        int end = content.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return List.of();
        }
        JsonNode array;
        try {
            array = JsonMappers.DEFAULT.readTree(content.substring(start, end + 1));
        } catch (IOException e) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (JsonNode q : array) {
            if (out.size() >= MAX_QUESTIONS) {
                break;
            }
            if (q.isTextual() && !q.asText().isBlank() && q.asText().strip().length() <= MAX_CHARS) {
                out.add(q.asText().strip());
            }
        }
        return out;
    }

    private static String resource(String path) {
        try (InputStream in = FollowUpQuestions.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("resource not found: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }
}
