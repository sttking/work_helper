package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.tool.AddContextHandler;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticNamespace;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 새 항목의 정체 — 그 항목을 부르는 이름(Expression·Join 은 name, Memory·Skill 은 이름, prompt 는 이름과 description,
 * Eval Case 는 질문)과, 그 이름이 한 version 에 이미 서 있는지. 더하는 편집 도구와 더하자는 Suggestion 이 이 판정 하나를 쓴다 —
 * 갈리면 큐가 받아 둔 Suggestion 을 [Apply] 가 이름 때문에 거절한다. Expression·Join·Semantic Context Skill 은 종류를 넘어
 * 한 이름공간({@link SemanticNamespace})을 나눠 갖는다.
 */
@Component
@RequiredArgsConstructor
public class NewItemIdentity {

    private final SemanticNamespace semanticNamespace;
    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final PromptMainRepository promptMainRepository;
    private final AgentCustomContextService agentCustomContextService;
    private final LayerVersionRepository layerVersionRepository;

    private static final String PROMPT = "prompt";
    private static final String MEMORY = "memory";
    private static final String SKILL = "skill";
    private static final String SEMANTIC_NAME = "sl-name:";
    private static final String QUESTION = "question:";

    /**
     * 이 도구가 새 항목을 더하면 그 정체의 키, 아니면(고치기·지우기, 모르는 도구, 이름이 빈 인자) null. 같은 키 둘은 그 항목의
     * 유일성 규칙이 같은 것으로 보는 둘이다 — Expression·Join 이름과 Eval Case 질문은 대소문자를 가르고, Memory·Skill 이름은 가르지
     * 않는다.
     */
    public static String keyOf(String tool, Map<String, ?> args) {
        if (tool == null || args == null) return null;
        if (ToolName.ADD_EXPRESSION.matches(tool) || ToolName.ADD_JOIN.matches(tool)) {
            String name = SemanticIdentityHelper.normalizeName(text(args.get("name")));
            return name == null ? null : SEMANTIC_NAME + name;
        }
        if (ToolName.SUGGEST_ADD_EVAL_CASE.matches(tool)) {
            String question = question(args);
            return question == null ? null : QUESTION + question;
        }
        if (ToolName.ADD_CONTEXT.matches(tool)) {
            String type = text(args.get("type"));
            String name = text(args.get("name"));
            if (type == null || name == null || name.isBlank()) return null;
            return switch (type.trim()) {
                // 같은 이름의 prompt 는 description 으로 갈린다.
                case PROMPT -> PROMPT + ":" + name.trim() + "\n" + descriptionOf(args);
                // Memory 와 Skill 은 한 소유자 안에서 이름을 나눠 갖는다.
                case MEMORY, SKILL -> "custom:" + AgentCustomContextService.titleKey(name);
                default -> null;
            };
        }
        return null;
    }

    /**
     * 이 도구가 더할 항목이 이름을 나눠 갖는 이름공간마다 하나씩의 키 — 둘이 하나라도 겹치면 하나를 더한 뒤 다른 하나는 이름 때문에
     * 거절된다. Semantic Context Skill 은 Memory·Skill 이름과 Semantic Layer 이름 두 공간에 선다. 새 항목이 아니면 빈 집합.
     */
    public static Set<String> keysOf(String tool, Map<String, ?> args) {
        Set<String> keys = new LinkedHashSet<>();
        String key = keyOf(tool, args);
        if (key == null) return keys;
        keys.add(key);
        if (semanticContextSkill(tool, args)) {
            keys.add(SEMANTIC_NAME + AgentCustomContextService.normalizeTitle(text(args.get("name"))));
        }
        return keys;
    }

    /**
     * 그 version 에 같은 정체의 항목이 이미 있으면 그것을 말하는 한 문장, 없거나 새 항목을 더하는 도구가 아니면 null. 다음에 할 일
     * (어느 도구로 고치라)은 호출자가 붙인다 — 편집 도구와 Suggest 도구가 권할 도구가 다르다.
     */
    @Transactional(readOnly = true)
    public String takenOn(Long versionId, String tool, Map<String, ?> args) {
        String key = keyOf(tool, args);
        if (key == null || versionId == null) return null;
        String name = text(args.get("name"));
        if (ToolName.ADD_EXPRESSION.matches(tool) || ToolName.ADD_JOIN.matches(tool)) {
            return heldInSemanticLayer(versionId, key.substring(SEMANTIC_NAME.length()), null);
        }
        if (ToolName.SUGGEST_ADD_EVAL_CASE.matches(tool)) {
            return EvalCaseLookup.byQuestion(evalCaseRepository, textStoreService, versionId, question(args))
                    .map(c -> "Eval Case #" + c.getDisplayNo()
                            + " already has this question — one question has one answer.")
                    .orElse(null);
        }
        if (key.startsWith(PROMPT + ":")) {
            return promptMainRepository.findByVersionIdAndPromptNameAndDescription(versionId, name.trim(),
                            descriptionOf(args))
                    .filter(PromptMain::isActive)
                    .map(p -> "A prompt named '" + name.trim() + "' with this description already exists.")
                    .orElse(null);
        }
        if (agentCustomContextService.universeTitleTaken(versionId, name)) {
            return "A Memory or Skill named '" + name.trim() + "' already exists.";
        }
        return semanticContextSkill(tool, args)
                ? heldInSemanticLayer(versionId, AgentCustomContextService.normalizeTitle(name),
                        SemanticNamespace.Holder.SKILL)
                : null;
    }

    // 더하는 쪽(SemanticLayerService·AgentCustomContextService)이 [Apply] 때 거절하는 판정 그대로다 — 같은 종류만 보면 Join·Skill·
    // 테이블이 쥔 이름의 Expression 을 큐가 받고 [Apply] 가 거절한다. Skill 끼리는 Memory·Skill 이름 판정이 먼저 본다.
    private String heldInSemanticLayer(Long versionId, String name, SemanticNamespace.Holder skip) {
        Set<SemanticNamespace.Holder> holders = semanticNamespace.holders(versionId, name);
        if (skip != null) holders.remove(skip);
        if (holders.isEmpty()) return null;
        return holders.stream().map(NewItemIdentity::kindOf).findFirst().orElseThrow() + " named '" + name
                + "' already exists — Expressions, Joins, Semantic Context Skills and tables share one set of names.";
    }

    private static String kindOf(SemanticNamespace.Holder holder) {
        return switch (holder) {
            case EXPRESSION -> "An Expression";
            case JOIN -> "A Join";
            case SKILL -> "A Skill";
            case TABLE -> "A table";
        };
    }

    // [[이름]] 인용의 대상이 될 Skill — 더하는 쪽이 같은 판정(SemanticContexts.isItem)으로 Semantic Layer 이름과 겹치는지 본다.
    // 실릴 자리를 읽지 못하면 아니라고 본다: 그 Suggestion 은 [Apply] 가 자리 때문에 거절한다.
    private static boolean semanticContextSkill(String tool, Map<String, ?> args) {
        if (!ToolName.ADD_CONTEXT.matches(tool) || !SKILL.equals(trimmed(args.get("type")))) return false;
        try {
            CustomContextScope scope = new CustomContextScope(
                    AddContextHandler.parseAgentTypes(texts(AddContextHandler.currentArgNames(args).get("agentTypes"))),
                    texts(args.get("nodes")) == null ? null : AddContextHandler.parseNodes(texts(args.get("nodes"))));
            return SemanticContexts.isItem(AgentCustomContextOwnerType.UNIVERSE, scope);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** {@link #takenOn} 을 그 Universe 의 active main 에 건다. main 이 없으면 null. */
    @Transactional(readOnly = true)
    public String takenOnMain(Long universeId, String tool, Map<String, ?> args) {
        if (universeId == null || keyOf(tool, args) == null) return null;
        return takenOn(mainOf(universeId), tool, args);
    }

    /** 그 Universe 의 main Version — 없으면 null. */
    public Long mainOf(Long universeId) {
        if (universeId == null) return null;
        return layerVersionRepository.findByUniverseIdAndBranchNameAndStatus(
                        universeId, LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE)
                .map(LayerVersion::getVersionId)
                .orElse(null);
    }

    private static String question(Map<String, ?> args) {
        String question = text(args.get("question"));
        return question == null || question.isBlank() ? null : question.trim();
    }

    // prompt 를 만들 때 빈 description 은 "" 로 선다.
    private static String descriptionOf(Map<String, ?> args) {
        String description = text(args.get("description"));
        return description == null ? "" : description.trim();
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String trimmed(Object value) {
        return value == null ? null : String.valueOf(value).trim();
    }

    private static List<String> texts(Object value) {
        if (value == null) return null;
        if (value instanceof Collection<?> values) return values.stream().map(NewItemIdentity::text).toList();
        return List.of(String.valueOf(value));
    }
}
