package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * invariant — quvi-data 로 가는 도구 호출의 진입점은 {@link ToolGate} 하나다. 자체 루프(nativeloop)도 릴레이 면도 같은 클래스를
 * 지나므로, 게이트를 건너뛰어 서버를 부르는 지름길이 생기면 이 시험이 깨진다.
 */
class ToolGateEntryTest {

    private static final Path MAIN = Path.of("src/main/java/com/daquv/quviagent");

    // McpClient 를 알아도 되는 곳 — 구현(mcp), 게이트와 그 조립(relay), 클라이언트를 만들어 릴레이에 넘기는 어댑터, 그리고 화면 자원을
    // 게이트(uiResource)로 읽고 그 결과의 형(Resource)과 오류(McpClientException)를 받는 세션 서비스. 트리거의 출처도 게이트로만 읽고 구독하며, 게이트가 돌려준 구독의 형과 오류를 받는다. 서버를 부르는 문장은 아니다.
    private static final Set<String> MAY_KNOW_THE_CLIENT = Set.of("relay/ToolGate.java", "relay/Relay.java",
            "adapter/nativeloop/NativeLoopAdapter.java", "session/SessionService.java", "secretcard/SecretCardDoor.java",
            "trigger/SourceServers.java", "trigger/SourceSubscriptions.java",
            // 도구의 목록과 outputSchema 만 읽는다 — 부르지 않는 것은 아래에서 본다.
            "toolscreen/ToolScreens.java",
            // 어댑터와 세션이 만든 클라이언트를 묶음의 한 자리로 감싸기만 한다.
            "adapter/McpEntry.java",
            // 사람이 자기 서버를 등록할 때 도구 목록만 읽어 본다. 그 길은 오류의 형(McpClientException)만 안다.
            "mcpregistry/PersonalMcpServers.java", "mcpregistry/PersonalRoutes.java");

    @Test
    void onlyTheGateKnowsHowToCallTheServerAndTheToolHandlerGoesThroughIt() throws IOException {
        List<String> knowers;
        try (Stream<Path> files = Files.walk(MAIN)) {
            knowers = files.filter(f -> f.toString().endsWith(".java")).filter(f -> !relative(f).startsWith("mcp/"))
                    .filter(f -> read(f).contains("McpClient")).map(ToolGateEntryTest::relative).sorted().toList();
        }
        assertThat(knowers).isSubsetOf(MAY_KNOW_THE_CLIENT);

        // 서버를 실제로 부르는 문장은 게이트 안에만 있다.
        assertThat(read(MAIN.resolve("relay/ToolGate.java"))).contains("upstream.call(");
        assertThat(read(MAIN.resolve("relay/Relay.java"))).doesNotContain(".call(");
        assertThat(read(MAIN.resolve("toolscreen/ToolScreens.java"))).contains("client.listTools()").doesNotContain("client.call");
        assertThat(read(MAIN.resolve("adapter/McpEntry.java"))).doesNotContain("client.");
        assertThat(read(MAIN.resolve("mcpregistry/PersonalMcpServers.java"))).contains("client.listTools()").doesNotContain("client.call");
        assertThat(read(MAIN.resolve("mcpregistry/PersonalRoutes.java"))).doesNotContain("HttpMcpClient");
        // 도구 핸들러는 게이트의 호출 하나로만 나간다.
        String handler = read(MAIN.resolve("runtime/tool/McpToolHandler.java"));
        assertThat(handler).contains("gate.callStructured(").doesNotContain("McpClient");
    }

    private static String relative(Path file) {
        return MAIN.relativize(file).toString().replace('\\', '/');
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
