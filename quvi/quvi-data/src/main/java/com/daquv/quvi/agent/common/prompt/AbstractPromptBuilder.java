package com.daquv.quvi.agent.common.prompt;

import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.agent.common.skill.SkillCatalog;
import com.daquv.quvi.agent.common.tool.SkillHandler;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextResolver;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs;

// nodePromptContent 미주입 시 IllegalStateException — silent fallback 없음.
@Slf4j
public abstract class AbstractPromptBuilder {

    protected String nodePromptContent;
    protected String systemPromptContent;

    protected AbstractPromptBuilder() {
        this.nodePromptContent = null;
        this.systemPromptContent = null;
    }

    public void setNodePromptContent(String content) {
        this.nodePromptContent = content;
    }

    public void setSystemPromptContent(String content) {
        this.systemPromptContent = content;
    }

    protected PromptTemplate getPrompt(PromptType promptType) {
        if (nodePromptContent == null || nodePromptContent.isEmpty()) {
            throw new IllegalStateException(
                    "Agent 에 prompt 가 설정되지 않았습니다: " + promptType.getPromptName());
        }
        log.debug("Agent 프롬프트 사용: {}", promptType.getPromptName());
        PromptTemplate template = PromptTemplate.from(nodePromptContent);
        if (systemPromptContent != null && !systemPromptContent.isEmpty()) {
            template.withSystemPrompt(systemPromptContent);
        }
        return template;
    }

    /**
     * 프롬프트 본문의 치환 토큰. {@code {{field}}} 는 모델에게 "이런 placeholder 를 쓰라"고
     * <b>설명하는</b> 텍스트고 {@code ${id}} 는 예시 코드의 JS 리터럴이라, 둘 다 치환 대상이 아니다.
     */
    private static final Pattern TOKEN =
            Pattern.compile("(?<![{$])\\{([a-z][a-z0-9_]*)}(?!})");

    /** custom context의 주입 토큰. node 는 이 이름을 format field 로 선언하는 것만으로 값을 받는다. */
    public static final String CUSTOM_CONTEXT_FIELD = "custom_context";

    /**
     * 옛 토큰. 배포된 프롬프트 <b>본문</b> 안에 있어 기계가 찾아 고칠 수도, 사람이 전수로 볼 수도
     * 없다 — 끊으면 그 배포의 custom context가 조용히 빈다. 치환 직전에 새 이름으로 접는다.
     */
    private static final String LEGACY_CUSTOM_CONTEXT_TOKEN = "{agent_context}";
    private static final String CUSTOM_CONTEXT_TOKEN = "{" + CUSTOM_CONTEXT_FIELD + "}";

    /**
     * 이 프롬프트가 서는 node 의 skill 표면 — 목록을 보일지, 무엇을 보일지를 정한다.
     *
     * @param skillToolLinked 그 node 의 tool 표면에 {@code Skill} 이 실제로 link 돼 있는가. node 가
     *                        tool-calling 인 것만으로는 부족하다 — 도구 link 는 배포마다 운영자가
     *                        정하므로, 안 붙은 배포에서 목록을 보이면 모델이 없는 도구를 부른다
     */
    public record SkillSurface(NodeType nodeType, boolean skillToolLinked) {

        /** 당길 수 없는 node — 목록 없이 memory 와 이미 로드된 본문만 받는다. */
        public static final SkillSurface NONE = new SkillSurface(null, false);

        boolean canPull() {
            return nodeType != null && nodeType.isToolCalling() && skillToolLinked;
        }
    }

    /**
     * custom context를 실어 치환한다 — <b>그 타입이 {@link #CUSTOM_CONTEXT_FIELD} 를 선언했을
     * 때만</b>. 선언하지 않은 node 는 아무것도 받지 않는다.
     *
     * <p>node 빌더가 각자 치환하지 않는 이유: 복제되면 새 node 마다 같은 코드를 옮겨야 하고, 그
     * 비용이 "이 node 에도 넣을까" 라는 제품 결정을 대신 내린다.
     */
    protected PromptTemplate substituteAll(PromptType type, PromptTemplate template,
                                           AgentDomainState state, SkillSurface surface,
                                           String... replacements) {
        String value = placeCustomContext(type, template, state, surface);
        if (value == null) {
            return substituteAll(type, template, replacements);
        }
        // 자리는 질문의 data 가 들어가기 전에 표지로 바꿔 둔다 — 질문에 든 {custom_context} 는 자리가 아니라 질문의
        // 글이다(먼저 치환하지 않으면 값이 user prompt 에 한 번 더 실린다). 값은 맨 끝에 넣어, 값 속 토큰도 data 로
        // 치환되지 않는다. 표지는 부를 때마다 새로 만들어 질문이 흉내 낼 수 없다.
        String marker = "\u0000" + UUID.randomUUID() + "\u0000";
        template.substituteAll(CUSTOM_CONTEXT_TOKEN, marker);
        String[] merged = new String[replacements.length + 2];
        System.arraycopy(replacements, 0, merged, 0, replacements.length);
        merged[replacements.length] = marker;
        merged[replacements.length + 1] = value;
        Set<String> fields = fieldsOf(replacements);
        fields.add(CUSTOM_CONTEXT_FIELD);
        return substitute(type, template, fields, merged);
    }

    /**
     * 넷이 한 자리에 이 순서로 선다 — universe memory → user memory → universe skill 목록 → user
     * skill 목록. 목록은 <b>당길 수 있는 node 의 값에만</b> 든다.
     *
     * @return 주입 자리에 넣을 값. 그 타입이 자리를 선언하지 않았으면 {@code null} — 아무것도 받지 않는다
     */
    private static String placeCustomContext(PromptType type, PromptTemplate template,
                                             AgentDomainState state, SkillSurface surface) {
        if (!declaresCustomContext(type)) {
            return null;
        }
        template.substituteAll(LEGACY_CUSTOM_CONTEXT_TOKEN, CUSTOM_CONTEXT_TOKEN);
        // 데이터를 넣기 전의 본문이라, 여기 든 토큰은 질문의 글이 아니라 자리다.
        if (carriesCustomContextSlot(template.getSystemPrompt(), template.getUserPrompt())) {
            noteInjectedMemories(type, state, surface);
        }
        return customContextValue(type, state, surface);
    }

    // 관측 기록은 해소된 memory 가 아니라 자리에 실린 memory 를 말해야 한다 — 고른 node 가 돌지 않았거나 그 prompt 에 자리가
    // 없으면 해소되고도 아무 데도 실리지 않는데, 그것을 "실렸다" 로 적으면 그 실패가 기록에서 사라진다.
    private static void noteInjectedMemories(PromptType type, AgentDomainState state, SkillSurface surface) {
        if (state == null || state.getCustomMemories() == null) {
            return;
        }
        NodeType node = nodeOf(type, surface);
        state.getCustomMemories().stream()
                .filter(m -> m.appliesTo(node))
                .forEach(state.getInjectedMemories()::add);
    }

    private static NodeType nodeOf(PromptType type, SkillSurface surface) {
        return surface != null && surface.nodeType() != null ? surface.nodeType() : CustomContextNodes.nodeOf(type);
    }

    /**
     * 그 node 의 {@code {custom_context}} 자리에 지금 실릴 값 — 프롬프트를 만들 때와 같은 계산이다. 자리에 실리는 글은 대화에 없어,
     * 남은 입력을 재는 쪽(ExecuteSql page 천장)이 따로 뺀다. 그 타입이 자리를 선언하지 않았으면 빈 문자열.
     */
    public static String customContextValue(PromptType type, AgentDomainState state, SkillSurface surface) {
        if (!declaresCustomContext(type) || state == null) {
            return "";
        }
        SkillSurface s = surface == null ? SkillSurface.NONE : surface;
        // 항목은 자기가 실릴 node 를 고른다 — 이 prompt 가 서는 node 를 고른 것만 여기 실린다. node 는 prompt type 에서
        // 유도한다: 당기지 못하는 node 는 SkillSurface 에 node 를 적지 않기 때문이다.
        NodeType node = nodeOf(type, s);
        List<SkillCatalog.Line> lines = s.canPull()
                ? SkillCatalogs.lines(SkillCatalogs.at(state.getSkills(), node)) : List.of();
        String catalog = SkillCatalog.block(lines);
        // 부른 node 는 본문을 자기 대화의 Skill 결과로 이미 들고 있다 — 다시 실으면 두 번 실리고, 로드할 때마다
        // system prompt 가 바뀌어 대화 전체가 cache 에서 떨어진다. 결과가 대화에서 사라졌을 때(압축)만 싣는다.
        Set<String> bodies = new LinkedHashSet<>(state.getLoadedSkills());
        if (s.canPull()) {
            bodies.removeAll(SkillHandler.loadedIn(state.getConversationMessages()));
        }
        return AgentCustomContextResolver.assemble(state.getCustomMemories(), node, catalog,
                state.getSkills(), bodies);
    }

    /**
     * 본문 중 하나라도 주입 자리 토큰(옛 이름 포함)을 가졌는가. 선언만으로는 아무것도 실리지 않는다 — 운영자가 본문에서 자리를
     * 지우는 것이 그 node 의 되돌리기다.
     */
    public static boolean carriesCustomContextSlot(String... bodies) {
        for (String body : bodies) {
            if (body != null && (body.contains(CUSTOM_CONTEXT_TOKEN) || body.contains(LEGACY_CUSTOM_CONTEXT_TOKEN))) {
                return true;
            }
        }
        return false;
    }

    /** agent 진입이 이것을 보고 해석기를 부를지 정한다 — 선언한 node 가 없으면 조회도 하지 않는다. */
    public static boolean declaresCustomContext(PromptType... types) {
        for (PromptType type : types) {
            if (type != null && type.getFormatFields().contains(CUSTOM_CONTEXT_FIELD)) {
                return true;
            }
        }
        return false;
    }

    // formatFields 불일치 시 warn만 남기고 진행.
    protected PromptTemplate substituteAll(PromptType type, PromptTemplate template, String... replacements) {
        return substitute(type, template, fieldsOf(replacements), replacements);
    }

    private static Set<String> fieldsOf(String... replacements) {
        Set<String> fields = new LinkedHashSet<>();
        for (int i = 0; i < replacements.length; i += 2) {
            fields.add(replacements[i].replace("{", "").replace("}", ""));
        }
        return fields;
    }

    private static PromptTemplate substitute(PromptType type, PromptTemplate template, Set<String> actual,
                                             String... replacements) {
        Set<String> expected = new LinkedHashSet<>(type.getFormatFields());
        if (!expected.equals(actual)) {
            log.warn("formatFields 불일치 [{}] expected={}, actual={}", type.getPromptName(), expected, actual);
        }
        PromptTemplate result = template.substituteAll(replacements);
        warnUnresolvedTokens(type, result);
        return result;
    }

    /**
     * 치환하고도 남은 토큰을 신호로 남긴다 — <b>그 토큰은 `{...}` 문자 그대로 LLM 에 실린다.</b>
     *
     * <p>위의 formatFields 검사로는 잡히지 않는다: 그것은 빌더가 <i>넘긴</i> 목록만 보고 프롬프트
     * <i>본문</i>은 보지 않기 때문이다. 그래서 DB 의 프롬프트가 옛 토큰을 들고 있으면 — seed 는
     * insert-if-absent 라 배포된 행을 갱신하지 않으므로 실제로 생긴다 — 규칙이 안 실리는데 로그에는
     * 아무 흔적이 없다. 이 domain 에서 가장 비싼 실패가 정확히 그 침묵이다.
     */
    private static void warnUnresolvedTokens(PromptType type, PromptTemplate result) {
        Set<String> left = new LinkedHashSet<>();
        collectTokens(result.getSystemPrompt(), left);
        collectTokens(result.getUserPrompt(), left);
        if (!left.isEmpty()) {
            log.warn("치환되지 않은 토큰이 그대로 실린다 [{}]: {} — 이 프롬프트가 옛 토큰을 들고 있는지"
                    + " 확인할 것(예: user_context/operator_context → custom_context)",
                    type.getPromptName(), left);
        }
    }

    private static void collectTokens(String content, Set<String> into) {
        if (content == null || content.isEmpty()) {
            return;
        }
        Matcher m = TOKEN.matcher(content);
        while (m.find()) {
            into.add(m.group(1));
        }
    }

}
