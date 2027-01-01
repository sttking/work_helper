package com.daquv.quviagent.runtime.loop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;

class FollowUpQuestionsTest {

    @Test
    void extractsRecentHumanMessagesUpToLimitInChronologicalOrder() {
        List<String> raw = List.of("첫째", "둘째", "셋째", "넷째", "다섯째", "여섯째", "일곱째", "여덟째");

        List<String> samples = FollowUpQuestions.extractStyleSamples(raw);

        assertThat(samples).hasSize(FollowUpQuestions.MAX_STYLE_SAMPLES)
                .containsExactly("셋째", "넷째", "다섯째", "여섯째", "일곱째", "여덟째");
    }

    @Test
    void filtersOutAutomatedSystemReportTriggerAndVoiceMessages() {
        List<String> raw = List.of(
                "이거 작년 거로도 보여줘",
                "[Added by the app, not typed by the person: ...]",
                "The system says: this Conversation Trigger failed: timeout",
                "This turn was opened by the Conversation Trigger \"daily\" for you, its owner.\nEvent: ...",
                "맡긴 작업에서 온 소식 1건입니다.\n## 요약 — 완료\n<session-data>\n내용\n</session-data>",
                "2 updates from handed-over work.\n<session-data>data</session-data>",
                "에이전트가 맡긴 작업입니다. 끝나면 마지막 답이 전달됩니다.",
                "이 대화가 기다리던 일의 소식 1건입니다.",
                "매출 알려줘\n[보이스로 한 부탁]\n매출 알려줘",
                "지역별로도 나눠봐\n\n[Files the person sent with this message, in the working directory: [\"a.csv\"]]"
        );

        List<String> samples = FollowUpQuestions.extractStyleSamples(raw);

        assertThat(samples).containsExactly("이거 작년 거로도 보여줘", "지역별로도 나눠봐");
    }

    @Test
    void clipsLongSamplesAndNormalizesWhitespace() {
        String longText = "가".repeat(FollowUpQuestions.MAX_STYLE_SAMPLE_CHARS + 20);
        List<String> samples = FollowUpQuestions.extractStyleSamples(List.of("줄바꿈\n\n  있는   질문이야", longText));

        assertThat(samples).hasSize(2);
        assertThat(samples.get(0)).isEqualTo("줄바꿈 있는 질문이야");
        assertThat(samples.get(1)).hasSize(FollowUpQuestions.MAX_STYLE_SAMPLE_CHARS + 1)
                .endsWith("…");
    }

    @Test
    void buildUserMessageIncludesStyleSectionOnlyWhenSamplesPresent() {
        String withoutSamples = FollowUpQuestions.buildUserMessage("매출 알려줘", "100억입니다.", List.of(), "ko");
        String withNullSamples = FollowUpQuestions.buildUserMessage("매출 알려줘", "100억입니다.", null, "ko");
        String withSamples = FollowUpQuestions.buildUserMessage("매출 알려줘", "100억입니다.",
                List.of("이거 표로 뽑아줘", "작년 거랑 비교해봐"), "ko");

        assertThat(withoutSamples).doesNotContain("Recent style samples");
        assertThat(withNullSamples).isEqualTo(withoutSamples);
        assertThat(withSamples)
                .contains("Recent style samples typed by this person")
                .contains("NEVER copy or reuse their topics or content")
                .contains("- 이거 표로 뽑아줘")
                .contains("- 작년 거랑 비교해봐");
    }

    @Test
    void askPassesStyleSamplesToLlmAndParsesResult() {
        LlmClient client = mock(LlmClient.class);
        LlmResponse response = mock(LlmResponse.class);
        when(response.getContent()).thenReturn("[\"작년 거랑 비교해봐\", \"지역별로 나눠줘\"]");
        when(client.callLLM(eq("followUps"), any(LlmRequest.class), isNull(), eq("wf-1")))
                .thenReturn(CompletableFuture.completedFuture(response));

        List<String> result = FollowUpQuestions.ask(() -> client, "이번 달 매출?", "100억입니다.",
                List.of("이거 표로 뽑아줘"), "ko", "cache-1", "wf-1", WorkflowRecorder.NONE);

        assertThat(result).containsExactly("작년 거랑 비교해봐", "지역별로 나눠줘");
        ArgumentCaptor<LlmRequest> captor = ArgumentCaptor.forClass(LlmRequest.class);
        verify(client).callLLM(eq("followUps"), captor.capture(), isNull(), eq("wf-1"));
        LlmRequest req = captor.getValue();
        assertThat(req.getSystemPrompt()).contains("NEVER bring in, copy, or reuse any topic");
        assertThat(req.getMessages().get(0).getContent()).contains("- 이거 표로 뽑아줘");
    }
}
