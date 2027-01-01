package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.GenerationInput;
import com.daquv.quviagent.runtime.loop.WorkflowRecorder;

/**
 * property — 도는 턴의 LLM 호출 입력은 호출마다 되풀이해 저장되지 않는다: 도구 호출 50번인 턴의 입력 기록이 전체로 적을 때의 1/10 보다 작고,
 * 그 기록에서 호출마다 보낸 입력을 한 글자까지 되살린다. 전체로 적은 옛 기록도 같은 길로 읽히고, 턴을 지우면 남는 것이 없다.
 * 2026-12-25: 운영 덤프가 닷새 만에 1 MB 에서 2.4 GB 로 늘었다(daquv-core/control-plane#1156).
 *
 * Rule: TR-I17
 */
@SpringBootTest
class GenerationInputStoreTest {

    @Autowired
    private QuringSessionRepository sessions;
    @Autowired
    private QuringWorkflowRepository workflows;
    @Autowired
    private QuringNodeRepository nodes;
    @Autowired
    private QuringSessionMemberRepository members;
    @Autowired
    private QuringEventRepository events;
    @Autowired
    private QuringGenerationRepository generations;
    @Autowired
    private QuringTextStoreRepository texts;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;
    @PersistenceContext
    private EntityManager em;

    private final Map<String, GenerationInput> sent = new LinkedHashMap<>();

    private DbSessionStore store(PlatformTransactionManager tm) {
        return new DbSessionStore(sessions, workflows, nodes, members, events, generations, texts, tm, Clock.systemUTC(),
                new AgentInstance("a", "boot-a"));
    }

    private static WorkflowLog begin(DbSessionStore store, String session, String workflow) {
        store.open(session, null, "nativeloop", "owner-1");
        WorkflowLog log = store.beginWorkflow(session, workflow, e -> { });
        log.emit(new OrchestratorEvent.WorkflowStarted(workflow));
        return log;
    }

    private String record(WorkflowLog log, String system, List<LlmMessage> talk, List<ToolDefinition> tools) {
        GenerationInput input = GenerationInput.of(LlmRequest.builder().systemPrompt(system)
                .messages(new ArrayList<>(talk)).tools(tools).build());
        String id = UUID.randomUUID().toString();
        sent.put(id, input);
        log.generation(new WorkflowRecorder.Generation(id, "m", 1, 1, 2, "ok", null, sent.size(), input, List.of()));
        return id;
    }

    // 20 KB 시스템 프롬프트, 1.5 KB 도구 정의 40개, 도구 결과 4 KB.
    private static String systemPrompt() {
        return "You are an agent. Follow the rules.\n".repeat(560);
    }

    private static List<ToolDefinition> tools() {
        List<ToolDefinition> tools = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            tools.add(ToolDefinition.builder().name("tool" + i).description("Reads something. ".repeat(80))
                    .parameters(Map.of("type", "object")).build());
        }
        return tools;
    }

    private static void toolRound(List<LlmMessage> talk, int i) {
        talk.add(LlmMessage.assistantWithToolCalls(List.of(ToolCall.builder().id("c" + i).name("tool" + i % 40)
                .arguments(Map.of("q", "row " + i)).build()), null));
        talk.add(LlmMessage.toolResult("c" + i, ("{\"row\":" + i + ",\"name\":\"가나다\"}\n").repeat(140)));
    }

    private long inputBytes(List<String> generationIds) {
        long bytes = 0;
        for (String id : generationIds) {
            for (String piece : jdbc.queryForList("SELECT content FROM quring_text_store WHERE entity_type = 'generation'"
                    + " AND entity_id = ? AND field_name <> 'output'", String.class, id)) {
                bytes += piece.getBytes(StandardCharsets.UTF_8).length;
            }
        }
        return bytes;
    }

    private long wholeBytes() {
        return sent.values().stream().flatMap(i -> i.toStoredFields().values().stream())
                .mapToLong(t -> t.getBytes(StandardCharsets.UTF_8).length).sum();
    }

    private void everyInputIsReadBackWhole(DbSessionStore store) {
        sent.forEach((id, input) -> assertThat(store.generationInput(id).equals(input.toStoredFields())).as(id).isTrue());
    }

    @Test
    void aTurnOfFiftyToolCallsKeepsEveryInputInATenthOfTheSpaceAndLeavesNothingWhenErased() {
        DbSessionStore store = store(transactionManager);
        String workflow = UUID.randomUUID().toString();
        WorkflowLog log = begin(store, UUID.randomUUID().toString(), workflow);
        List<LlmMessage> talk = new ArrayList<>(List.of(LlmMessage.user("question")));
        record(log, systemPrompt(), talk, tools());
        for (int i = 0; i < 50; i++) {
            toolRound(talk, i);
            record(log, systemPrompt(), talk, tools());
        }

        long before = wholeBytes();
        long after = inputBytes(List.copyOf(sent.keySet()));
        System.out.printf("[input size] one turn, 50 tool calls: whole=%,d bytes, stored=%,d bytes (%.1f%%)%n", before,
                after, 100.0 * after / before);
        assertThat(after * 10).isLessThan(before);
        everyInputIsReadBackWhole(store);

        new TransactionTemplate(transactionManager).executeWithoutResult(s -> ConversationRetention.eraseTurns(em,
                List.of(workflow)));
        assertThat(inputBytes(List.copyOf(sent.keySet()))).isZero();
    }

    @Test
    void shortTurnsRepeatTheConversationOncePerTurn() {
        DbSessionStore store = store(transactionManager);
        String session = UUID.randomUUID().toString();
        List<LlmMessage> talk = new ArrayList<>();
        List<String> firstOfTurn = new ArrayList<>();
        for (int turn = 0; turn < 10; turn++) {
            WorkflowLog log = begin(store, session, UUID.randomUUID().toString());
            talk.add(LlmMessage.user("question " + turn));
            firstOfTurn.add(record(log, systemPrompt(), talk, tools()));
            for (int i = 0; i < 4; i++) {
                toolRound(talk, turn * 4 + i);
                record(log, systemPrompt(), talk, tools());
            }
            talk.add(LlmMessage.assistant("answer " + turn));
        }

        long before = wholeBytes();
        long after = inputBytes(List.copyOf(sent.keySet()));
        System.out.printf("[input size] ten turns, 4 tool calls each: whole=%,d bytes, stored=%,d bytes (%.1f%%)%n",
                before, after, 100.0 * after / before);
        // 턴의 첫 호출은 전체다 — 한 턴만 지워도 다른 턴의 기록이 온전하다.
        assertThat(firstOfTurn).allSatisfy(id -> assertThat(texts.findPieces("generation", List.of(id), "inputDelta")).isEmpty());
        assertThat(after * 3).isLessThan(before);
        everyInputIsReadBackWhole(store);
    }

    @Test
    void anInputWrittenWholeByAnEarlierVersionIsReadTheSameWay() {
        GenerationInput input = GenerationInput.of(LlmRequest.builder().systemPrompt("s")
                .messages(List.of(LlmMessage.user("old"))).tools(tools()).build());
        String id = UUID.randomUUID().toString();
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> input.toStoredFields().forEach(
                (field, text) -> new QuringTexts(texts).write(QuringTexts.GENERATION, id, field, text)));

        assertThat(store(transactionManager).generationInput(id)).isEqualTo(input.toStoredFields());
    }

    @Test
    void aCallThatCouldNotBeWrittenIsNotWhatTheNextOnePointsAt() {
        AtomicBoolean down = new AtomicBoolean();
        DbSessionStore store = store(new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                if (down.get()) {
                    throw new CannotCreateTransactionException("down");
                }
                return transactionManager.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                transactionManager.commit(status);
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactionManager.rollback(status);
            }
        });
        WorkflowLog log = begin(store, UUID.randomUUID().toString(), UUID.randomUUID().toString());
        List<LlmMessage> talk = new ArrayList<>(List.of(LlmMessage.user("question")));
        record(log, systemPrompt(), talk, tools());
        toolRound(talk, 1);
        down.set(true);
        String lost = record(log, systemPrompt(), talk, tools());
        down.set(false);
        sent.remove(lost);
        toolRound(talk, 2);
        String next = record(log, systemPrompt(), talk, tools());

        assertThat(texts.findPieces("generation", List.of(next), "inputDelta")).isNotEmpty();
        everyInputIsReadBackWhole(store);
    }
}
