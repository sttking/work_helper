package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolChoice;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.GenerationInput;

/**
 * invariant — 앞 호출과 다른 것만 적은 입력을 되살리면 전체로 적은 것과 칸도 글도 한 글자까지 같다. 대화가 뒤에 붙기만 하는 때뿐 아니라
 * 압축이 앞을 갈아 끼우거나, 마지막 말에 지시가 덧붙었다 빠지거나, 도구 정의가 늘고 줄어도 그렇다.
 *
 * Rule: TR-I17
 */
class GenerationInputDeltaTest {

    private final Map<String, Map<String, String>> stored = new HashMap<>();
    private final Map<String, Map<String, String>> whole = new HashMap<>();
    private GenerationInputDelta.Sent last;
    private int calls;

    private String call(String system, List<LlmMessage> messages, List<ToolDefinition> tools, ToolChoice choice) {
        GenerationInput input = GenerationInput.of(LlmRequest.builder().systemPrompt(system)
                .messages(new ArrayList<>(messages)).tools(tools).toolChoice(choice).build());
        String id = "g" + ++calls;
        GenerationInputDelta.Encoded encoded = GenerationInputDelta.encode(id, input, last);
        last = encoded.sent();
        stored.put(id, encoded.fields());
        whole.put(id, input.toStoredFields());
        return id;
    }

    private Map<String, String> restored(String id) {
        return GenerationInputDelta.restore(id, x -> stored.getOrDefault(x, Map.of()));
    }

    private void everyCallIsRestoredWhole() {
        whole.forEach((id, fields) -> assertThat(restored(id)).as(id).isEqualTo(fields));
    }

    private static ToolDefinition tool(String name) {
        return ToolDefinition.builder().name(name).description("does \"" + name + "\"\n[1],{2}" + "설명 ".repeat(50))
                .parameters(Map.of("type", "object")).build();
    }

    private static LlmMessage asks(String id, Object value) {
        return LlmMessage.assistantWithToolCalls(List.of(ToolCall.builder().id(id).name("lookup")
                .arguments(Map.of("q", value)).build()), null);
    }

    private static final String SYSTEM = "시스템 지시 ".repeat(200);

    @Test
    void aGrowingConversationIsWrittenAsWhatWasAddedAndRestoredWhole() {
        List<ToolDefinition> tools = List.of(tool("a"), tool("b"));
        List<LlmMessage> talk = new ArrayList<>(List.of(LlmMessage.user("질문 ".repeat(300))));
        call(SYSTEM, talk, tools, null);
        talk.add(asks("c1", 1.0E10));
        talk.add(LlmMessage.toolResult("c1", "{\"rows\":[[1,\"a\\\\b\"]],\"more\":\"]}\"}\r\n😀\u2028\u0001"));
        String second = call(SYSTEM, talk, tools, null);
        String same = call(SYSTEM, talk, tools, ToolChoice.NONE);

        assertThat(stored.get(second)).containsOnlyKeys(GenerationInputDelta.FIELD);
        assertThat(stored.get(second).get(GenerationInputDelta.FIELD)).startsWith(
                "{\"base\":\"g1\",\"systemPrompt\":true,\"messages\":{\"runs\":[[0,1],[2]],\"added\":[{");
        assertThat(stored.get(same)).containsOnlyKeys(GenerationInputDelta.FIELD, GenerationInput.FIELD_TOOL_CHOICE);
        everyCallIsRestoredWhole();
    }

    @Test
    void compactionAReplacedLastMessageAndChangedToolsAndPromptAreRestored() {
        List<LlmMessage> talk = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            talk.add(LlmMessage.user("same words"));
            talk.add(LlmMessage.assistant("answer " + i + "x".repeat(200)));
        }
        call(SYSTEM, talk, List.of(tool("a")), null);
        List<LlmMessage> noted = new ArrayList<>(talk);
        noted.set(noted.size() - 1, LlmMessage.user("answer now"));
        call(SYSTEM, noted, List.of(tool("a"), tool("b")), ToolChoice.NONE);
        call(SYSTEM, talk, List.of(tool("b"), tool("a"), tool("c")), null);
        List<LlmMessage> compacted = new ArrayList<>(List.of(LlmMessage.user("[summary]")));
        compacted.addAll(talk.subList(16, talk.size()));
        String afterCompaction = call(SYSTEM, compacted, List.of(tool("c")), null);
        call(SYSTEM + "바뀜", compacted, null, null);
        call(null, compacted, null, null);
        call(SYSTEM, List.of(), List.of(tool("a")), null);

        assertThat(stored.get(afterCompaction).get(GenerationInputDelta.FIELD)).contains("\"added\":[{\"role\":\"user\","
                + "\"content\":\"[summary]\"}]");
        everyCallIsRestoredWhole();
    }

    @Test
    void randomlyEditedConversationsAreRestored() {
        Random random = new Random(20261225);
        List<LlmMessage> talk = new ArrayList<>();
        List<ToolDefinition> tools = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            switch (random.nextInt(6)) {
                case 0 -> tools.add(random.nextInt(tools.size() + 1), tool("t" + random.nextInt(8)));
                case 1 -> {
                    if (!tools.isEmpty()) {
                        tools.remove(random.nextInt(tools.size()));
                    }
                }
                case 2 -> {
                    if (!talk.isEmpty()) {
                        talk.subList(0, random.nextInt(talk.size())).clear();
                    }
                }
                case 3 -> talk.add(random.nextInt(talk.size() + 1), asks("c" + random.nextInt(3), random.nextDouble()));
                default -> talk.add(LlmMessage.user("말 " + random.nextInt(5)));
            }
            call(random.nextInt(9) == 0 ? null : SYSTEM + random.nextInt(2), talk, new ArrayList<>(tools), null);
        }
        assertThat(stored.values()).filteredOn(f -> f.containsKey(GenerationInputDelta.FIELD)).hasSizeGreaterThan(200);
        everyCallIsRestoredWhole();
    }

    @Test
    void aCallWithNothingInCommonIsWrittenWhole() {
        call("one", List.of(LlmMessage.user("a")), null, null);
        String other = call("two", List.of(LlmMessage.user("b")), null, null);

        assertThat(stored.get(other)).isEqualTo(whole.get(other));
    }

    @Test
    void aMessageLongerThanTheParserLimitIsRestored() {
        List<LlmMessage> talk = new ArrayList<>(List.of(LlmMessage.user("a".repeat(21_000_000))));
        call(SYSTEM, talk, null, null);
        talk.add(LlmMessage.user("b"));
        String second = call(SYSTEM, talk, null, null);

        assertThat(restored(second).get(GenerationInput.FIELD_MESSAGES).length())
                .isEqualTo(whole.get(second).get(GenerationInput.FIELD_MESSAGES).length());
    }

    @Test
    void aCallWhoseEarlierCallIsGoneIsRefused_notShownAsIfItWereWhole() {
        List<LlmMessage> talk = new ArrayList<>(List.of(LlmMessage.user("질문 ".repeat(100))));
        String first = call(SYSTEM, talk, null, null);
        talk.add(LlmMessage.assistant("b"));
        String second = call(SYSTEM, talk, null, null);
        stored.remove(first);

        assertThatThrownBy(() -> restored(second)).isInstanceOf(IllegalStateException.class).hasMessageContaining(first);
    }
}
