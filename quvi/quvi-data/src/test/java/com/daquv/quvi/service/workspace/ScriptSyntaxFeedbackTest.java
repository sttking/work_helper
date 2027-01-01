package com.daquv.quvi.service.workspace;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.agent.common.tool.workspace.BashHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.fileextract.FileTextExtractor;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 셸이 .html·.js 를 바꾼 호출은 브라우저가 멈출 구문 오류 자리(줄·그 줄의 글자)를 파일마다 같은 응답에
 *          돌려주고, 파일은 그대로 둔다(막지 않는다). 오류가 없으면 키 자체를 싣지 않는다 — 검사했다는 말도 하지 않는다.
 *
 * Rule: SBX-C3
 */
class ScriptSyntaxFeedbackTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };

    @TempDir
    Path root;

    private static AgentState state() {
        AgentState s = new AgentState();
        s.agentContext().setUserId("u");
        s.setSessionId("s-1");
        return s;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> bash(String command) throws Exception {
        BashHandler<AgentState> h = new BashHandler<>(SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7),
                new WorkspaceExtracts(new FileTextExtractor()), new ReadBudget(4096, TokenEstimator.fixed(1)));
        Map<String, Object> out = JSON.readValue(whenSuccess("Bash", h.execute(state(), "Bash", Map.of("command", command))), MAP);
        assertThat(out.get("success")).isEqualTo(true);
        return (Map<String, Object>) out.get("data");
    }

    @Test
    void aBrokenScriptIsReportedAndTheFileIsStillWritten() throws Exception {
        Map<String, Object> out = bash("""
                cat > outputs/page.html <<'EOF'
                <html><head><title>t</title></head><body>
                <script>
                var a = (1 + ;
                </script>
                </body></html>
                EOF
                """);

        assertThat(Files.exists(root.resolve("u/s-1/outputs/page.html"))).isTrue();
        Map<?, ?> byFile = (Map<?, ?>) out.get("syntaxErrors");
        List<?> errors = (List<?>) byFile.get("outputs/page.html");
        assertThat(errors).hasSize(1);
        Map<?, ?> first = (Map<?, ?>) errors.get(0);
        assertThat(first.get("line")).isEqualTo(3);
        assertThat(first.get("text")).isEqualTo("var a = (1 + ;");
    }

    @Test
    void aCleanFileCarriesNoSyntaxKey_andOtherFileKindsAreNotChecked() throws Exception {
        Map<String, Object> clean = bash("echo '<html><head></head><body><script>var a = 1;</script></body></html>' > outputs/ok.html");
        Map<String, Object> csv = bash("echo '(1 + ;,2' > outputs/x.csv");

        assertThat(clean).doesNotContainKey("syntaxErrors");
        assertThat(csv).doesNotContainKey("syntaxErrors");
    }

    @Test
    void anEditThatBreaksTheScriptIsReported_andOneThatFixesItIsNot() throws Exception {
        bash("echo 'var a = (1 + 2);' > outputs/app.js");

        Map<String, Object> broke = bash("sed -i 's/(1 + 2)/(1 + /' outputs/app.js");
        Map<String, Object> fixed = bash("sed -i 's/(1 + ;/(1 + 2);/' outputs/app.js");

        assertThat(String.valueOf(((Map<?, ?>) broke.get("syntaxErrors")).keySet())).isEqualTo("[outputs/app.js]");
        assertThat(fixed).doesNotContainKey("syntaxErrors");
    }
}
