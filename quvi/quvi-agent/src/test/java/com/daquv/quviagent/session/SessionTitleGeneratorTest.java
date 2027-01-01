package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.Chosen;
import com.daquv.quviagent.store.SessionTitles;

/**
 * invariant — a conversation's title is written by the model its own turns answer with, read for the conversation's
 * owner and Universe, never by one closed to the owner. The model name of Claude Code or Codex is not a registered
 * model, so there the owner's default writes it.
 *
 * Rule: LLM-I24
 */
class SessionTitleGeneratorTest {

    @Test
    void theTitleIsAskedOfTheModelTheConversationsTurnsAnswerWith() {
        assertThat(askedFor("nativeloop", new Chosen("in-house", "high"))).containsExactly("owner1|7|in-house");
        assertThat(askedFor("nativeloop", Chosen.NONE)).containsExactly("owner1|7|null");
        assertThat(askedFor("claude", new Chosen("vendor-model", null))).containsExactly("owner1|7|null");
        assertThat(askedFor("codex", new Chosen("vendor-model", null))).containsExactly("owner1|7|null");
    }

    // 턴을 일으킨 사람(u1)은 대화의 주인(owner1)이 아니다
    private static List<String> askedFor(String orchestrator, Chosen chosen) {
        SessionStore store = store(orchestrator, chosen);
        when(store.entries("s1", "u1", null, 20)).thenReturn(List.of(
                new SessionStore.StoredEntry("w1", new Entry.UserMessage("e1", "hello", false, "u1", List.of()),
                        true, "completed", "person", "u1", "all", false, null)));
        List<String> asked = new ArrayList<>();
        SessionTitleGenerator gen = new SessionTitleGenerator(store, (owner, universe, model) -> {
            asked.add(owner + "|" + universe + "|" + model);
            return null;
        }, Runnable::run);
        gen.titledProvisionally("s1", "hello");
        gen.ended("s1", "w1", "u1", "completed");
        return asked;
    }

    private static SessionStore store(String orchestrator, Chosen chosen) {
        SessionStore store = mock(SessionStore.class);
        when(store.find("s1", "u1")).thenReturn(Optional.of(new SessionStore.SessionInfo("s1", "idle", 0L, null,
                "owner1", "hello", 0L, null, null, false)));
        when(store.universe("s1")).thenReturn(Optional.of(7L));
        when(store.orchestratorOf("s1")).thenReturn(Optional.ofNullable(orchestrator));
        when(store.chosen("s1")).thenReturn(chosen);
        return store;
    }

    @Test
    void cleanGenerated_stripsDecorationsAndNoise() {
        assertThat(SessionTitles.cleanGenerated("제목: \"Issue 375 유저 설정 알림.\"")).isEqualTo("Issue 375 유저 설정 알림");
        assertThat(SessionTitles.cleanGenerated("Title: **Session token reissue**")).isEqualTo("Session token reissue");
        assertThat(SessionTitles.cleanGenerated("Not logged in · Please run /login")).isEmpty();
        assertThat(SessionTitles.cleanGenerated("...")).isEmpty();
        assertThat(SessionTitles.cleanGenerated(null)).isEmpty();
    }

    @Test
    void ended_generatesTitleAndReplacesProvisional() {
        SessionStore store = store(null, Chosen.NONE);
        LlmClient client = mock(LlmClient.class);
        when(store.entries("s1", "u1", null, 20)).thenReturn(List.of(
                new SessionStore.StoredEntry("w1", new Entry.UserMessage("e1", "사이드바 제목 수정 없애고 자동 생성 넣어줘", false, "u1", List.of()),
                        true, "completed", "person", "u1", "all", false, null),
                new SessionStore.StoredEntry("w1", new Entry.AgentMessage("e2", "네, 반영하겠습니다."),
                        true, "completed", "agent", "agent", "all", false, null)
        ));
        LlmResponse resp = LlmResponse.builder().content("세션 제목 자동 생성").build();
        when(client.callLLM(eq("sessionTitle"), any(), eq(null), eq("w1")))
                .thenReturn(CompletableFuture.completedFuture(resp));
        when(store.replaceTitleIf("s1", "사이드바 제목 수정 없애고 자동 생성 넣어줘", "세션 제목 자동 생성")).thenReturn(true);

        SessionTitleGenerator gen = new SessionTitleGenerator(store, (owner, universe, model) -> client, Runnable::run);
        gen.titledProvisionally("s1", "사이드바 제목 수정 없애고 자동 생성 넣어줘");
        gen.ended("s1", "w1", "u1", "completed");

        verify(store).replaceTitleIf("s1", "사이드바 제목 수정 없애고 자동 생성 넣어줘", "세션 제목 자동 생성");
    }

    @Test
    void ended_skipsWhenNotProvisionallyTitled() {
        SessionStore store = store(null, Chosen.NONE);
        LlmClient client = mock(LlmClient.class);

        SessionTitleGenerator gen = new SessionTitleGenerator(store, (owner, universe, model) -> client, Runnable::run);
        gen.ended("s1", "w1", "u1", "completed");

        verify(client, never()).callLLM(any(), any(), any(), any());
        verify(store, never()).replaceTitleIf(any(), any(), any());
    }

    @Test
    void ended_swallowsLlmErrorsSilently() {
        SessionStore store = store(null, Chosen.NONE);
        LlmClient client = mock(LlmClient.class);
        when(store.entries("s1", "u1", null, 20)).thenReturn(List.of(
                new SessionStore.StoredEntry("w1", new Entry.UserMessage("e1", "hello", false, "u1", List.of()),
                        true, "completed", "person", "u1", "all", false, null)
        ));
        when(client.callLLM(eq("sessionTitle"), any(), eq(null), eq("w1")))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("boom")));

        SessionTitleGenerator gen = new SessionTitleGenerator(store, (owner, universe, model) -> client, Runnable::run);
        gen.titledProvisionally("s1", "hello");
        gen.ended("s1", "w1", "u1", "completed");

        verify(store, never()).replaceTitleIf(any(), any(), any());
    }
}
