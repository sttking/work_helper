package com.daquv.quviagent.llm.vertex;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Purpose: invariant — 서비스 계정 key 파일의 경로는 Vertex 자격 증명 로드가 던지는 예외 어디에도(원인 사슬 포함) 실리지 않는다.
 * 연결 시험이 그 예외의 메시지를 응답으로 돌려주므로, 경로가 실리면 서버 안의 파일 위치가 호출한 사람에게 나간다.
 */
class VertexKeyFilePathNotInMessagesTest {

    private static final LlmHttpTransport TX = new LlmHttpTransport();

    private static VertexClient clientWithKeyFile(String path) {
        return new VertexClient(LlmConfig.builder()
                .url("").modelName("google/gemini-2.5-flash").modelType("vertex").temperature(0.1).maxTokens(1000)
                .jsonKeyFile(path).customHeaders(Collections.emptyMap()).vertexLocation("us-central1")
                .build(), TX);
    }

    private static void assertNoPathInChain(Throwable thrown, String path, String name) {
        assertThat(thrown).isNotNull();
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).doesNotContain(path).doesNotContain(name);
        }
    }

    @Test
    void aMissingKeyFileIsReportedWithoutItsPath(@TempDir Path dir) {
        String missing = dir.resolve("no-such-key.json").toString();

        Throwable thrown = catchThrowable(() -> clientWithKeyFile(missing).buildRequestUrl());

        assertNoPathInChain(thrown, missing, "no-such-key");
    }

    @Test
    void anUnreadableKeyFileIsReportedWithoutItsPath(@TempDir Path dir) throws Exception {
        // 있지만 읽히지 않는 파일 — 원인 예외(파일 읽기)는 경로를 단다.
        Path unreadable = Files.createDirectory(dir.resolve("a-directory-not-a-key.json"));

        Throwable thrown = catchThrowable(() -> clientWithKeyFile(unreadable.toString()).buildRequestUrl());

        assertNoPathInChain(thrown, unreadable.toString(), "a-directory-not-a-key");
    }
}
