package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.tool.ConversationMessage;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs;

import lombok.extern.slf4j.Slf4j;

/**
 * skill(Product skill·custom skill)의 본문을 이 실행에 싣는다.
 *
 * <p><b>본문은 tool result 로 원문 그대로 돌아간다</b> — 머리 한 줄({@link #RESULT_HEAD} + 이름) 뒤에 등록된
 * 마크다운 그대로. JSON 문자열로 감싸면 줄바꿈·따옴표가 {@code \n}·{@code \"} 로 보여 모델이 절차를 읽기 어렵다.
 * 부른 node 는 이 결과가 대화에 남아 있는 동안 system prompt 로 본문을 다시 받지 않는다 — 대화가 곧 로드의
 * 증거다({@link #loadedIn}). 도구를 못 부르는 node 는 도구 기록을 못 보므로 {@code custom_context} 로 받는다.
 *
 * <p><b>후보는 진입에서 확정된 목록뿐이다.</b> 소유·활성 상태·개인 컨텍스트 토글 판정을 여기서 다시
 * 하지 않는다 — 판정이 두 곳에 살면 한쪽이 빠진다. 다만 후보는 실행 전체의 것이라 다른 node 가 고른 skill 도
 * 들어 있다 — 찾기와 이름 안내는 부른 node 가 고른 것으로 좁힌다. 카탈로그와 범위가 다르면 이름만 알아도
 * 고르지 않은 node 에 본문이 실린다.
 */
@Slf4j
public class SkillHandler extends AbstractToolHandler<AgentDomainState, SkillArgs> {

    /** 성공 결과의 첫 줄 머리. 대화에서 로드 증거를 읽는 열쇠라 바꾸면 이미 쌓인 session 의 증거가 사라진다. */
    static final String RESULT_HEAD = "Launching skill: ";

    private final NodeType node;

    public SkillHandler(NodeType node) {
        super(SkillArgs.class);
        this.node = node;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.SKILL.matches(toolName);
    }

    @Override
    protected String handle(AgentDomainState state, String toolName, SkillArgs args) {
        if (args == null || args.skill() == null || args.skill().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "skill is required. Available skills: " + available(state));
        }

        SkillCatalogs.Skill skill = SkillCatalogs.find(candidates(state), args.skill());
        if (skill == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Unknown skill '" + args.skill() + "'. Available skills: " + available(state));
        }

        // 다시 불러도 본문이 대화에서 사라졌으면(압축·절단) 다시 준다 — 증거가 없는데 "이미 로드됨" 만 돌려주면
        // 모델은 절차를 영영 못 읽는다.
        boolean fresh = state.loadSkillIfAbsent(skill.name());
        if (!fresh && loadedIn(state.getConversationMessages()).contains(skill.name())) {
            return "Skill already loaded: " + skill.name()
                    + " — its instructions are earlier in this conversation.";
        }

        // 프롬프트에 실리는 값은 빌더가 node 마다 다시 만든다 — 여기서는 로드 사실만 남긴다.
        log.info("skill 로드: {} (누적 {})", skill.name(), state.getLoadedSkills());
        return RESULT_HEAD + skill.name() + "\n\n" + (skill.body() == null ? "" : skill.body().strip());
    }

    /** 대화에 본문이 남아 있는 skill 이름. */
    public static Set<String> loadedIn(List<ConversationMessage> conversation) {
        Set<String> loaded = new LinkedHashSet<>();
        ToolResults.forEachPair(conversation, (call, content) -> {
            String name = loadedName(call, content);
            if (name != null) {
                loaded.add(name);
            }
        });
        return loaded;
    }

    private static String loadedName(ToolCall call, String content) {
        if (!ToolName.SKILL.matches(call.getName()) || content == null || !content.startsWith(RESULT_HEAD)) {
            return null;
        }
        int eol = content.indexOf('\n');
        String name = (eol < 0 ? content.substring(RESULT_HEAD.length())
                : content.substring(RESULT_HEAD.length(), eol)).strip();
        return name.isEmpty() ? null : name;
    }

    private List<SkillCatalogs.Skill> candidates(AgentDomainState state) {
        return SkillCatalogs.at(state.getSkills(), node);
    }

    private String available(AgentDomainState state) {
        return String.join(", ", SkillCatalogs.names(candidates(state)));
    }
}
