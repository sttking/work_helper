package com.daquv.quviagent.llmsetting;

import com.daquv.quviagent.llm.config.LlmSettings;
import com.daquv.quviagent.llm.config.RegisteredCredentials;
import com.daquv.quviagent.llm.common.LlmFailures;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-29 (#2551) 연결 테스트가 실패하면 원인 사슬의 가장 깊은 문구를 화면에 그대로 돌려줬다.
 * vertex 의 Service Account 파일이 있기는 한데 읽히지 않으면(디렉터리·권한) 첫 호출에서 실패하고, 그 문구가 서버의 절대 경로
 * ({@code /…/sa.json (Permission denied)})라 "Test LLM" 응답에 서버 파일 경로가 실려 나갔다.
 */
class LlmConnectivityHidesKeyFilePathTest {

    @TempDir
    Path tempDir;

    @Test
    @Timeout(30)
    void anUnreadableServiceAccountFileFailsTheTestWithoutItsPath() throws IOException {
        // 디렉터리는 있기는 하지만 읽히지 않는다 — root 로 도는 CI 에서 권한으로는 재현되지 않는다
        Path unreadableSaFile = Files.createDirectories(tempDir.resolve("keys").resolve("vertex-sa.json"));
        String keys = "{\"version\":\"1.0\",\"credentials\":{\"vertex\":{\"json_key_file\":\""
                + unreadableSaFile + "\",\"location\":\"us-central1\"}}}";
        LlmConnectivityTester tester = new LlmConnectivityTester(new LlmHttpTransport());
        ReflectionTestUtils.setField(tester, "testTimeoutMs", 10_000L);

        LlmSettings settings = LlmSettings.builder()
                .llmModelType("vertex")
                .llmModelName("gemini-test")
                .llmStreaming(false)
                .llmMaxTokens(128)
                .build();
        ConnectivityTestResult result = tester.test(() -> RegisteredCredentials.config(settings, keys));

        assertThat(result.ok()).isFalse();
        // 경로는 Vertex 자격증명 단계가 문구에서 이미 뺀다 — 가릴 경로가 남지 않으니 [경로] 표지도 없다.
        assertThat(result.message()).doesNotContain(tempDir.toString());
    }

    @Test
    void aUrlInAProviderMessageKeepsItsPath() {
        assertThat(LlmFailures.redactPaths("404 from https://gw.example/v1/responses: expected '<publisher>/<model>'"))
                .isEqualTo("404 from https://gw.example/v1/responses: expected '<publisher>/<model>'");
    }
}
