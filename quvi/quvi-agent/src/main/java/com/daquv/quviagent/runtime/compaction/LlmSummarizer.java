package com.daquv.quviagent.runtime.compaction;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ResponseFormatDto;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.runtime.loop.SupportCalls;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;

/**
 * 접을 메시지를 LLM 한 번(너무 길면 나눠서 여러 번)으로 요약한다. 실패는 던지지 않고 빈 문자열이다 — 압축은 보조라
 * 실패해도 턴이 깨지지 않고 호출자가 원본을 지킨다.
 *
 * <p>요약 대상이 입력 상한을 넘으면 앞 절반을 먼저 요약하고 그 요약을 뒤 절반 앞에 실어 다시 요약한다.
 */
@Slf4j
public final class LlmSummarizer implements ContextCompactor.Summarizer {

    private static final String SYSTEM_PROMPT = resource("/prompts/context_compact.system.prompt");
    private static final String USER_PROMPT = resource("/prompts/context_compact.user.prompt");
    private static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "summary", Map.of("type", "string",
                            "description", "The summary the agent continues from: goal, user requirements and "
                                    + "constraints (quoted verbatim), decisions, progress (done / in progress / "
                                    + "blocked), values to keep verbatim, where to look again, and what was being done.")),
            "required", List.of("summary"),
            "additionalProperties", false);

    private final Supplier<LlmClient> llm;
    private final String cacheKey;
    private final WorkflowRecorder recorder;
    private final int maxInputChars;
    private final int maxToolResultChars;

    /** @param maxInputChars 호출 한 번의 입력 상한(글자). 압축 모델 창에서 출력 예약분을 뺀 값 */
    public LlmSummarizer(LlmClient llm, int maxInputChars) {
        this(() -> llm, maxInputChars, null, WorkflowRecorder.NONE);
    }

    /**
     * @param cacheKey 대화의 cache 라우팅 키 — 요약도 그 대화의 요청이다. null 이면 싣지 않는다
     * @param recorder 요약 호출이 남는 턴의 기록
     */
    public LlmSummarizer(Supplier<LlmClient> llm, int maxInputChars, String cacheKey, WorkflowRecorder recorder) {
        this.recorder = recorder;
        this.llm = llm;
        this.cacheKey = cacheKey;
        this.maxInputChars = Math.max(maxInputChars, 4_000);
        this.maxToolResultChars = Math.max(1_000, this.maxInputChars / 16);
    }

    @Override
    public String summarize(List<LlmMessage> older) {
        try {
            return fold(older, "");
        } catch (Exception e) {
            log.warn("context compact 요약 실패 (non-fatal): {}", e.toString());
            return "";
        }
    }

    // 앞 조각의 요약이 비면(실패) 거기서 멈춘다 — 빈 요약이 돌아가면 호출자가 원본을 지킨다.
    private String fold(List<LlmMessage> messages, String carried) {
        List<LlmMessage> input = withCarried(carried, messages);
        if (messages.size() < 2 || fits(input)) {
            return callOnce(input);
        }
        int mid = splitPoint(messages);
        String first = fold(messages.subList(0, mid), carried);
        if (first.isBlank()) {
            return "";
        }
        return fold(messages.subList(mid, messages.size()), first);
    }

    private String callOnce(List<LlmMessage> input) {
        String user = USER_PROMPT.replace("{conversation_text}", render(input));
        LlmRequest request = LlmRequest.builder()
                .systemPrompt(SYSTEM_PROMPT)
                .messages(new ArrayList<>(List.of(LlmMessage.user(user))))
                .responseFormat(ResponseFormatDto.builder().name("context_compact").schema(SCHEMA).build())
                .cacheKey(cacheKey)
                .build();
        LlmClient client = llm.get();
        LlmResponse response;
        try {
            response = client.callLLM("contextCompact", request, null, null).join();
        } catch (RuntimeException e) {
            SupportCalls.failed(recorder, WorkflowRecorder.COMPACTION_CALL_NODE, client, request, e);
            throw e;
        }
        SupportCalls.answered(recorder, WorkflowRecorder.COMPACTION_CALL_NODE, client, request, response);
        return extractSummary(response == null ? null : response.getContent());
    }

    private static List<LlmMessage> withCarried(String carried, List<LlmMessage> messages) {
        if (carried.isBlank()) {
            return messages;
        }
        List<LlmMessage> input = new ArrayList<>(messages.size() + 1);
        input.add(LlmMessage.user(ContextCompactor.SUMMARY_HEAD + carried));
        input.addAll(messages);
        return input;
    }

    private boolean fits(List<LlmMessage> messages) {
        return (long) SYSTEM_PROMPT.length() + USER_PROMPT.length() + render(messages).length() <= maxInputChars;
    }

    // 렌더링 길이의 절반에 가장 가까운 경계. tool 결과 앞은 피한다 — 호출과 결과가 다른 조각으로 갈리면
    // 앞 조각 요약은 결과 없는 호출을, 뒤 조각은 무엇의 결과인지 모르는 결과를 본다.
    private int splitPoint(List<LlmMessage> messages) {
        long[] prefix = new long[messages.size() + 1];
        for (int i = 0; i < messages.size(); i++) {
            prefix[i + 1] = prefix[i] + render(List.of(messages.get(i))).length();
        }
        long half = prefix[messages.size()] / 2;
        int best = -1;
        int fallback = 1;
        for (int i = 1; i < messages.size(); i++) {
            if (Math.abs(prefix[i] - half) < Math.abs(prefix[fallback] - half)) {
                fallback = i;
            }
            LlmMessage m = messages.get(i);
            if (m != null && !"tool".equals(m.getRole())
                    && (best < 0 || Math.abs(prefix[i] - half) < Math.abs(prefix[best] - half))) {
                best = i;
            }
        }
        return best > 0 ? best : fallback;
    }

    /** user/assistant 본문, assistant thinking, tool call(name+args), tool 결과(상한 truncate)를 모두 담는다. */
    String render(List<LlmMessage> messages) {
        StringBuilder sb = new StringBuilder();
        for (LlmMessage msg : messages) {
            if (msg == null) {
                continue;
            }
            String role = msg.getRole();
            if ("user".equals(role)) {
                // code 가 다시 적는 구획은 요약에 넣지 않는다 — 넣으면 옛 계획이 요약 본문으로 옮겨 가 새 계획과 어긋난다.
                String text = ContextCompactor.withCarried(ContextCompactor.userText(msg), "");
                if (!text.isBlank()) {
                    sb.append("[User]\n").append(text).append("\n\n");
                }
            } else if ("assistant".equals(role)) {
                if (msg.getThinking() != null && !msg.getThinking().isBlank()) {
                    sb.append("[Thinking]\n").append(msg.getThinking()).append("\n\n");
                }
                if (msg.getContent() != null && !msg.getContent().isBlank()) {
                    sb.append("[Assistant]\n").append(msg.getContent()).append("\n\n");
                }
                if (msg.getToolCalls() != null) {
                    for (ToolCall tc : msg.getToolCalls()) {
                        if (tc == null) {
                            continue;
                        }
                        sb.append("[Tool Call: ").append(tc.getName()).append("]\n");
                        if (tc.getArguments() != null) {
                            sb.append(truncate(tc.getArguments().toString())).append("\n\n");
                        }
                    }
                }
            } else if ("tool".equals(role) && msg.getContent() != null && !msg.getContent().isBlank()) {
                sb.append("[Tool Result]\n").append(truncate(msg.getContent())).append("\n\n");
            }
        }
        return sb.toString();
    }

    private String truncate(String s) {
        if (s == null) {
            return "";
        }
        if (s.length() <= maxToolResultChars) {
            return s;
        }
        return s.substring(0, maxToolResultChars) + "\n... [" + (s.length() - maxToolResultChars) + "자 생략]";
    }

    /**
     * 구조화 응답 {@code {summary}} 에서 summary 를 꺼낸다. 빈 문자열이면 압축 실패다. JSON 으로 시작했는데 summary 를 못 꺼내면
     * 출력 한도에 잘린 응답이다 — 끝이 없는 요약이 다음 문맥이 되니 실패로 두고 원본을 지킨다.
     */
    static String extractSummary(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        if (!trimmed.startsWith("{")) {
            return trimmed;
        }
        try {
            JsonNode summary = JsonMappers.DEFAULT.readTree(trimmed).get("summary");
            if (summary != null && summary.isTextual() && !summary.asText().isBlank()) {
                return summary.asText();
            }
            log.warn("context compact 응답에 summary 가 없어 압축 실패로 둔다 ({}자)", trimmed.length());
        } catch (Exception e) {
            log.warn("context compact 응답 JSON 파싱 실패 — 잘린 응답으로 보고 압축 실패로 둔다 ({}자)", trimmed.length());
        }
        return "";
    }

    private static String resource(String path) {
        try (InputStream in = LlmSummarizer.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("resource not found: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }
}
