package com.daquv.quviagent.session;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.adapter.claude.ClaudeAdapter;
import com.daquv.quviagent.adapter.codex.CodexAdapter;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llmsetting.LlmModels;
import com.daquv.quviagent.store.AnswerBubbles;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionTitles;
import com.daquv.quviagent.store.TurnWatch;
import com.daquv.quviagent.support.PersonTags;

import lombok.extern.slf4j.Slf4j;

/**
 * 첫 턴이 끝난 대화의 제목을 비동기로 자동 생성한다(기존 q-play {@code WebChatTitleService} 이식).
 *
 * <p>첫 말이 도착하면 먼저 앞부분으로 임시 제목을 채워 목록이 비지 않게 하고, 첫 턴이 끝나면 그 대화의 턴이 답하는
 * 모델로 짧은 명사구 제목을 지어 임시 제목 그대로일 때만 갈아 끼운다. 사람이 이미 이름을 바꿨거나 트리거가 제목을 미리 붙인 대화는
 * 건드리지 않으며, 실패해도 조용히 임시 제목을 유지한다.
 */
@Slf4j
@Component
public final class SessionTitleGenerator implements TurnWatch {

    private static final String SYSTEM_PROMPT = resource("/prompts/session-title.prompt");
    private static final int MAX_MESSAGES = 4;
    private static final int EXCERPT_MAX = 600;
    private static final int MAX_TOKENS = 80;
    private static final long TIMEOUT_MS = 15_000;

    /** 대화의 주인·Universe·고른 모델로 부를 client 를 정한다 — universe·model 은 null 일 수 있고, 등록부가 없으면 null 을 준다. */
    interface ConversationLlm {
        LlmClient of(String owner, Long universe, String model);
    }

    private final SessionStore store;
    private final ConversationLlm llm;
    private final Executor executor;
    private final ExecutorService ownedExecutor;

    private final Map<String, String> pending = new ConcurrentHashMap<>();
    private final Set<String> inflight = ConcurrentHashMap.newKeySet();

    @Autowired
    public SessionTitleGenerator(SessionStore store, ObjectProvider<LlmModels> models) {
        this.store = store;
        this.llm = (owner, universe, model) -> {
            LlmModels m = models.getIfAvailable();
            return m == null ? null
                    : m.forConversation(owner, universe, model, null, m.deploymentDefault()).get();
        };
        this.ownedExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "session-title");
            t.setDaemon(true);
            return t;
        });
        this.executor = this.ownedExecutor;
        store.watchTurns(this);
    }

    SessionTitleGenerator(SessionStore store, ConversationLlm llm, Executor executor) {
        this.store = store;
        this.llm = llm;
        this.executor = executor;
        this.ownedExecutor = null;
        store.watchTurns(this);
    }

    @PreDestroy
    void shutdown() {
        if (ownedExecutor != null) {
            ownedExecutor.shutdownNow();
        }
    }

    @Override
    public void titledProvisionally(String sessionId, String provisionalTitle) {
        if (sessionId != null && provisionalTitle != null && !provisionalTitle.isBlank()) {
            pending.putIfAbsent(sessionId, provisionalTitle);
        }
    }

    @Override
    public void ended(String sessionId, String workflowId, String person, String status) {
        if (sessionId == null || person == null) {
            return;
        }
        String provisional = pending.remove(sessionId);
        if (provisional == null) {
            return;
        }
        if (!inflight.add(sessionId)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    compose(sessionId, workflowId, person, provisional);
                } finally {
                    inflight.remove(sessionId);
                }
            });
        } catch (RuntimeException e) {
            inflight.remove(sessionId);
            log.debug("[session-title] start failed for {}: {}", sessionId, e.toString());
        }
    }

    private void compose(String sessionId, String workflowId, String person, String provisional) {
        try {
            List<SessionStore.StoredEntry> entries = store.entries(sessionId, person, null, 20);
            String talk = excerpt(entries);
            if (talk.isEmpty()) {
                return;
            }
            LlmClient client = clientFor(sessionId, person);
            if (client == null) {
                return;
            }
            LlmRequest request = LlmRequest.builder()
                    .systemPrompt(SYSTEM_PROMPT)
                    .messages(new ArrayList<>(List.of(LlmMessage.user("Conversation:\n" + talk))))
                    .maxTokens(MAX_TOKENS)
                    .build();
            LlmResponse response = client.callLLM("sessionTitle", request, null, workflowId)
                    .get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
            String title = SessionTitles.cleanGenerated(response == null ? null : response.getContent());
            if (title.isEmpty()) {
                return;
            }
            if (store.replaceTitleIf(sessionId, provisional, title)) {
                log.debug("[session-title] {} -> {}", sessionId, title);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("[session-title] skipped for {}: {}", sessionId, e.toString());
        }
    }

    // 제목에는 대화의 말과 답이 실린다 — 주인에게 닫힌 모델로 나가지 않게 턴과 같은 규칙으로 고른다.
    private LlmClient clientFor(String sessionId, String person) {
        SessionStore.SessionInfo session = store.find(sessionId, person).orElse(null);
        if (session == null) {
            return null;
        }
        String orchestrator = store.orchestratorOf(sessionId).orElse(null);
        // 제목은 등록 모델이 짓는다 — Claude Code·Codex 의 모델 이름은 거기 없다.
        String model = ClaudeAdapter.ID.equals(orchestrator) || CodexAdapter.ID.equals(orchestrator)
                ? null : store.chosen(sessionId).model();
        return llm.of(session.ownerId(), store.universe(sessionId).orElse(null), model);
    }

    static String excerpt(List<SessionStore.StoredEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (SessionStore.StoredEntry se : entries) {
            if (count >= MAX_MESSAGES) {
                break;
            }
            Entry entry = se.entry();
            if (entry instanceof Entry.UserMessage u && u.text() != null && !u.text().isBlank()) {
                sb.append("User: ").append(head(u.text())).append('\n');
                count++;
            } else if (entry instanceof Entry.AgentMessage a && a.text() != null && !a.text().isBlank()) {
                sb.append("Assistant: ").append(head(AnswerBubbles.joined(a.text()))).append('\n');
                count++;
            }
        }
        return sb.toString().strip();
    }

    private static String head(String text) {
        String s = PersonTags.plain(text).strip().replaceAll("\\s*\\R\\s*", " ");
        return s.length() > EXCERPT_MAX ? s.substring(0, EXCERPT_MAX).strip() + "…" : s;
    }

    private static String resource(String path) {
        try (InputStream in = SessionTitleGenerator.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing prompt resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read prompt resource: " + path, e);
        }
    }
}
