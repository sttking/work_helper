package com.daquv.quviagent.starterquestion;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpPrompt;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.relay.ToolRules;
import lombok.extern.slf4j.Slf4j;

/**
 * 붙은 MCP 서버가 그 사람에게 내놓은 prompt 가운데 인자 없는 것 — 빈 대화의 첫 질문이다. 어느 서버의 prompt 든 같은 규칙이다. 읽기는 그
 * 사람의 grant 로 문({@link ToolGate})을 지나므로 서버가 그 사람의 권한으로 푼다.
 *
 * <p>계약: 던지지 않는다 — 붙은 서버가 없거나, prompt 를 내지 않거나, 못 닿으면 {@link StarterQuestions.Universe#NONE} 이다.
 */
@Slf4j
final class ServerPromptStarterQuestions implements StarterQuestions.UniverseReader {

    /**
     * 목록의 {@code _meta} 에 서버가 싣는 "다시 읽으면 다른 문장이 뽑힐 수 있다" — MCP 표준에 자리가 없어 그 서버의 이름 공간으로 온다.
     * 없으면 다시 뽑기 단추가 서지 않을 뿐이다.
     */
    static final String META_REDRAWABLE = "com.daquv.quvi/redrawable";

    // 서버가 낼 수 있는 가장 많은 줄: 고정한 것 위에 뽑힌 것 세 칸 묶음이 각 5칸. 그 위로 보내는 줄은 쓰지 않는다.
    static final int MAX_LINES = StarterQuestionLimits.MAX_COUNT + 3 * 5;

    private final Relay relay;
    private final PersonRuns runs;
    private final PersonMcpTokens mcpTokens;
    private final AttachedServers servers;
    private final Function<String, ToolRules> toolRules;

    /** @param toolRules 사람 → 그 사람에게 걸린 것 — 만나지 않는 서버의 prompt 는 읽지 않는다 */
    ServerPromptStarterQuestions(Relay relay, PersonRuns runs, PersonMcpTokens mcpTokens, AttachedServers servers,
                                 Function<String, ToolRules> toolRules) {
        this.relay = relay;
        this.runs = runs;
        this.mcpTokens = mcpTokens;
        this.servers = servers;
        this.toolRules = toolRules;
    }

    @Override
    public StarterQuestions.Universe of(PersonKey person) {
        if (servers.isEmpty()) {
            return StarterQuestions.Universe.NONE;
        }
        String owner = person.ownerId();
        try {
            // 읽는 것도 그 사람의 일이다 — 막힌 계정이면 읽지 않는다.
            if (!runs.startRun(owner)) {
                return StarterQuestions.Universe.NONE;
            }
            ToolGate gate = relay.reader(owner, null, servers.only(toolRules.apply(owner)::meets), s -> mcpTokens.supplier(owner, s.url()), null);
            try {
                return of(gate.listPrompts());
            } finally {
                gate.close();
            }
        } catch (McpConsentRequired e) {
            // 동의는 그 사람의 첫 질문이 묻는다 — 빈 대화 화면이 열릴 때마다 묻지 않는다.
            return StarterQuestions.Universe.NONE;
        } catch (RuntimeException e) {
            log.warn("[StarterQuestion] 서버의 prompt 를 못 읽어 그 출처는 비운다: {}", e.toString());
            return StarterQuestions.Universe.NONE;
        }
    }

    // 인자가 있는 prompt 는 채울 값이 있어야 보낼 수 있다 — 첫 질문이 아니다. 문장은 title, 없으면 이름이다.
    static StarterQuestions.Universe of(List<McpPrompt> prompts) {
        List<String> lines = new ArrayList<>();
        boolean redrawable = false;
        for (McpPrompt prompt : prompts) {
            redrawable |= Boolean.TRUE.equals(prompt.listMeta().get(META_REDRAWABLE));
            if (prompt.takesArguments()) {
                continue;
            }
            String question = (prompt.title() != null && !prompt.title().isBlank() ? prompt.title() : prompt.name())
                    .strip();
            if (!question.isEmpty() && question.length() <= StarterQuestionLimits.MAX_LENGTH
                    && lines.size() < MAX_LINES) {
                lines.add(question);
            }
        }
        return lines.isEmpty() ? StarterQuestions.Universe.NONE
                : new StarterQuestions.Universe(List.copyOf(lines), redrawable);
    }
}
