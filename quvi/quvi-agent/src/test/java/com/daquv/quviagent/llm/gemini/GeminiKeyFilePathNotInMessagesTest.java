package com.daquv.quviagent.llm.gemini;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Purpose: invariant — 서비스 계정 key 파일의 경로는 클라이언트 조립이 던지는 예외 어디에도(원인 사슬 포함) 실리지 않는다. 연결 시험이
 * 그 예외의 가장 깊은 메시지를 응답으로 돌려주므로, 경로가 실리면 서버 안의 파일 위치가 호출한 사람에게 나간다.
 */
class GeminiKeyFilePathNotInMessagesTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    private static GeminiClient clientWithKeyFile(String path) {
        return new GeminiClient(LlmConfig.builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent")
                .modelName("gemini-2.0-flash").modelType("gemini").temperature(0.1).maxTokens(1024)
                .jsonKeyFile(path).build(), TX);
    }

    @Test
    void aMissingKeyFileIsReportedWithoutItsPath(@TempDir Path dir) {
        String missing = dir.resolve("no-such-key.json").toString();

        Throwable thrown = catchThrowable(() -> clientWithKeyFile(missing));

        assertThat(thrown).isNotNull();
        assertThat(rootMessage(thrown)).doesNotContain(missing).doesNotContain("no-such-key");
    }

    @Test
    void anUnreadableKeyFileIsReportedWithoutItsPath(@TempDir Path dir) throws Exception {
        // 있지만 읽히지 않는 파일 — 원인 예외(파일 읽기)는 경로를 단다. SDK client 는 첫 호출에서 만들어진다.
        Path unreadable = Files.createDirectory(dir.resolve("a-directory-not-a-key.json"));
        LlmRequest request = LlmRequest.builder().messages(List.of(LlmMessage.user("hello"))).build();

        Throwable thrown = catchThrowable(() -> clientWithKeyFile(unreadable.toString())
                .callModelStructured(request, null, null).join());

        assertThat(thrown).isNotNull();
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).doesNotContain(unreadable.toString())
                    .doesNotContain("a-directory-not-a-key");
        }
    }

    // 연결 시험이 사람에게 돌려주는 글과 같은 것 — 원인 사슬의 가장 깊은 메시지
    private static String rootMessage(Throwable t) {
        String best = t.getMessage();
        for (Throwable cur = t; cur.getCause() != null && cur.getCause() != cur; cur = cur.getCause()) {
            if (cur.getCause().getMessage() != null && !cur.getCause().getMessage().isBlank()) {
                best = cur.getCause().getMessage();
            }
        }
        return best == null ? t.getClass().getSimpleName() : best;
    }
}
