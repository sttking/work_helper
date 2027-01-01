package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.WorkflowStatus;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.ToolCall;

/**
 * boundary — 띄워 둔 실제 quvi-data 의 quvi({@code /mcp/data}) 에 붙어 질문 하나를 끝까지 돌리는 수동 실행. 평소에는 건너뛴다:
 * {@code -Dquvi.realMcp.url=<주소> -Dquvi.realMcp.token=<접근 토큰>} 을 줄 때만 돈다. LLM 은 스텁이라 모델 품질이 아니라
 * 어댑터↔quvi-data 의 길(발견·호출·결과·정규화 이벤트)을 본다. 돌면 겪은 일을 표준 출력에 적는다.
 */
@EnabledIfSystemProperty(named = "quvi.realMcp.url", matches = ".+")
class RealQuviDataRunTest {

    @Test
    void aQuestionRunsToTheEndAgainstARealQuvi() throws Exception {
        String url = System.getProperty("quvi.realMcp.url");
        String token = System.getProperty("quvi.realMcp.token");
        String tool = System.getProperty("quvi.realMcp.tool", "ListTables");

        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000));
        llm.then(req -> {
            System.out.println("[model sees tools] " + req.getTools().stream().map(t -> t.getName()).toList());
            return LlmResponse.ofToolCalls(java.util.List.of(
                    ToolCall.builder().id("call-1").name(tool).arguments(Map.of()).build()), null, "raw");
        }).then(req -> LlmResponse.ofText("The data source answered with: "
                + ScriptedLlm.toolResults(req).get(0).lines().findFirst().orElse(""), "raw"));

        OrchestratorSession session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT).open(new OpenRequest("real-1",
                Optional.empty(), TurnSetup.NONE, Workspace.none(), new McpEntry(URI.create(url), () -> token),
                CredentialSource.none(), SandboxTier.TIER_0));
        EventLog log = new EventLog();
        session.events().subscribe(log);
        try {
            String question = "Which tables can I ask about?";
            System.out.println("[question] " + question);
            session.say(new UserInput(question));
            OrchestratorEvent.WorkflowCompleted completed = (OrchestratorEvent.WorkflowCompleted) log.await(
                    e -> e instanceof OrchestratorEvent.WorkflowCompleted);

            for (OrchestratorEvent e : log.events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.ToolCall c) {
                    System.out.println("[tool call] " + c.name() + " " + c.arguments());
                } else if (e instanceof OrchestratorEvent.EntryCompleted d && d.entry() instanceof Entry.ToolCall c) {
                    String result = c.result() == null ? "" : c.result();
                    System.out.println("[tool result] " + c.state() + " (" + result.length() + " chars) "
                            + result.substring(0, Math.min(result.length(), 300)).replace('\n', ' '));
                } else if (e instanceof OrchestratorEvent.EntryCompleted d && d.entry() instanceof Entry.AgentMessage m) {
                    System.out.println("[answer] " + m.text());
                } else if (e instanceof OrchestratorEvent.WorkflowCompleted t) {
                    System.out.println("[turn completed] " + t.status() + (t.error() == null ? "" : " " + t.error()));
                }
            }
            assertThat(completed.status()).isEqualTo(WorkflowStatus.COMPLETED);
        } finally {
            session.close();
        }
    }
}
