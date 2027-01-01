package com.daquv.quvi.service.agentcustomcontext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 등록된 universe 소유 custom context 중 이 실행에 실릴 것을 확정해 state 에 싣고, node 프롬프트에 실을 문자열로 만든다.
 * 사람 소유 항목은 여기서 읽지 않는다 — 그것을 싣는 turn 은 quring 의 Orchestrator 뿐이다.
 *
 * <p><b>확정은 agent 단위, 굳히기는 node 단위다.</b> 항목은 자기가 실릴 agent({@code agentTypes})와 그 안의
 * node({@code nodes})를 고른다. 해석기는 agent 로 걸러 후보를 state 에 싣고, 프롬프트 빌더가 자기 node 로 한 번 더
 * 걸러 블록을 만든다({@link #memoryBlock}·{@link #assemble}).
 *
 * <p>선별은 실행의 종류를 보지 않는다 — 평가 실행도 운영과 같은 블록을 받는다. 평가에서만 다르게
 * 실리면 채점되는 것이 운영에서 실제로 실리는 것과 달라져, 스위트가 그 차이를 영영 못 잡는다.
 *
 * <p><b>요청당 한 번만 돈다.</b> node 마다 부르면 조회도 발동 판정도 node 수만큼 반복된다 — 판정은
 * LLM 호출이라 그 반복이 그대로 지연이 된다. 결과를 state 에 실어두면 관측 기록도 공짜로 생긴다.
 *
 * <p><b>어떤 실패도 질의를 막지 않는다.</b> 답변 프롬프트 빌더는 예외를 삼키고 치환하지 않은 원본
 * 템플릿을 돌려주므로, 여기서 예외가 새면 프롬프트 전체가 날것으로 LLM 에 실린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentCustomContextResolver {

    private static final String BODY_FIELD = "body";

    // 머리는 모델이 읽는다 — 코드의 소유 이름(universe)이 아니라 모델이 아는 말로 누구의 지시인지를 적는다.
    private static final String HEADING = "# Organization memory";
    /** 로드된 skill 의 머리 — memory 블록과 갈라 둔다. 이름은 {@code Skill} 의 인자라 싣는다. */
    private static final String LOADED_SKILL_HEADING = "# Loaded skill: ";
    /** 같은 범위에 켜진 memory 가 여럿일 때의 경계. */
    private static final String SEPARATOR = "\n\n---\n\n";

    private final AgentCustomContextRepository agentCustomContextRepository;
    private final TextStoreService textStoreService;
    private final ContextVersionResolver versionResolver;
    private final CustomContextScopes scopes;
    private final SeedPromptLanguage promptLanguage;

    /**
     * 이 질의에 실릴 custom context를 확정해 state 에 싣는다. node 프롬프트 빌더는 그 결과만 읽는다.
     *
     * <p><b>어느 agent 든 부를 수 있다</b> — custom context는 특정 agent 의 것이 아니라
     * {@code ToolCallingAgentContext} 에 산다. 실제로 프롬프트에 실릴지는 그 node 가
     * {@code custom_context} 를 format field 로 선언했는지가 정한다.
     *
     * <p><b>여기서 확정되는 것은 memory 뿐이다.</b> skill 은 후보 목록만 싣고 본문은 모델이
     * {@code Skill} 을 부른 뒤에 붙는다 — 그래서 이 메서드는 LLM 을 부르지 않는다.
     *
     * @param versionId version 좌표. {@code null} 이면 현재 main — 그 축이 없는 agent 는 이렇게 부른다
     * @param agentType 부르는 agent. 이 agent 를 {@code agentTypes} 로 지목한 항목만 실린다 —
     *                     질의용으로 쓴 지시가 운영자 bot 에 실리면 안 된다
     */
    public void resolveInto(AgentDomainState state, Long versionId, AgentType agentType) {
        state.setCustomMemories(new ArrayList<>());
        // 제품 skill 은 DB 와 무관하게 선다 — 아래가 어디서 멈춰도 남는다.
        List<SkillCatalogs.Skill> productSkills =
                ProductSkills.forAgent(agentType, promptLanguage.code());
        state.setSkills(new ArrayList<>(productSkills));
        try {
            // 이 실행의 version 이 곧 항목의 좌표라, Branch 실행은 그 Branch 의 행을 그대로 본다.
            Long scopeVersionId = versionResolver.resolve(versionId);
            List<AgentCustomContext> eligible = agentCustomContextRepository.findByVersionIdAndOwnerTypeAndOwnerKey(
                            scopeVersionId, AgentCustomContextOwnerType.UNIVERSE,
                            AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                    .stream().filter(AgentCustomContext::isActive).toList();
            // memory 와 skill 후보 양쪽에 같은 거름이 걸린다 — 본문을 읽기 전에 거른다. node 는 여기서 거르지
            // 않는다: 한 실행이 여러 node 를 지나므로 node 의 거름은 프롬프트 빌더의 일이다.
            Map<Long, CustomContextScope> declared = scopes.byId(eligible);
            List<AgentCustomContext> pool = eligible.stream()
                    .filter(c -> declared.get(c.getId()).includes(agentType))
                    .toList();
            // memory 와 skill 후보의 본문을 한 번에 읽는다 — 이 메서드는 매 질의 턴의 첫 LLM 호출 앞에 있다.
            Map<String, String> bodies = readBodies(pool);

            List<CustomMemory> memory = new ArrayList<>();
            for (Map.Entry<AgentCustomContext, String> entry
                    : withBodies(pool, AgentCustomContextKind.MEMORY, bodies)) {
                AgentCustomContext c = entry.getKey();
                memory.add(new CustomMemory(
                        c.getTitle(), entry.getValue(), declared.get(c.getId()).nodes()));
            }
            state.setCustomMemories(memory);

            // skill 후보의 본문을 여기서 읽는다 — 로드 시점에 읽으면 도구 호출이 text_store 왕복을
            // 떠안고, 실패하면 모델이 빈 응답을 받는다. 본문이 없는 행은 후보에서 빠진다.
            List<SkillCatalogs.Skill> skills = new ArrayList<>(productSkills);
            for (Map.Entry<AgentCustomContext, String> entry
                    : withBodies(pool, AgentCustomContextKind.SKILL, bodies)) {
                AgentCustomContext c = entry.getKey();
                // 이름이 곧 Skill 의 인자다 — 제품 skill 과 겹치면 어느 쪽을 부른 건지 가를 수 없다.
                if (SkillCatalogs.find(productSkills, c.getTitle()) != null) {
                    log.warn("[AgentCustomContext] 제품 skill 과 이름이 겹쳐 custom skill 을 싣지 않는다: {}",
                            c.getTitle());
                    continue;
                }
                skills.add(new SkillCatalogs.Skill(c.getTitle(), c.getDescription(), entry.getValue(),
                        c.getOwnerType(), declared.get(c.getId()).nodes()));
            }
            state.setSkills(skills);

            log.info("[AgentCustomContext] versionId={} agentType={} memory={} skillCandidates={}",
                    scopeVersionId, agentType, describe(memory), SkillCatalogs.names(skills));

        } catch (Exception e) {
            // 전부 비운다 — 부분 성공 상태로 진행하면 어느 쪽이 실렸는지가 로그에만 남는다.
            log.warn("[AgentCustomContext] 해석 실패 — 컨텍스트 없이 진행 (versionId={}, agentType={})",
                    versionId, agentType, e);
            state.setCustomMemories(new ArrayList<>());
            state.setSkills(new ArrayList<>(productSkills));
        }
    }

    /**
     * 이 node 의 memory 블록. node 가 {@code null} 이면 node 를 가리지 않는다.
     *
     * <p>적용될 것이 없으면 <b>빈 문자열</b>이다 — 빈 블록도 남기지 않는다.
     */
    public static String memoryBlock(List<CustomMemory> memories, NodeType node) {
        if (memories == null) {
            return "";
        }
        return render(memories.stream().filter(m -> m.appliesTo(node)).toList());
    }

    /**
     * 주입 값을 만든다 — memory → skill 목록 → 이미 로드된 skill 의 본문 순이다.
     *
     * <p>로드된 본문을 memory 블록에 섞지 않는다 — 그 블록은 "조건 없이 실리는 것" 의 경계이고,
     * 로드된 것은 이번 실행에만 실린다. 섞으면 관측 기록에서 둘을 가를 수 없다.
     *
     * @param node 이 값이 실릴 node. 그 node 를 고르지 않은 memory·skill 본문은 빠진다. {@code null} 이면 가리지 않는다
     * @param skillList 당길 수 있는 node 에만 주는 목록 블록. 없으면 빈 문자열
     */
    public static String assemble(List<CustomMemory> memories, NodeType node, String skillList,
                                  List<SkillCatalogs.Skill> skills, Set<String> loadedNames) {
        List<String> parts = new ArrayList<>();
        String memoryContext = memoryBlock(memories, node);
        if (!memoryContext.isEmpty()) {
            parts.add(memoryContext);
        }
        if (skillList != null && !skillList.isBlank()) {
            parts.add(skillList.strip());
        }
        if (loadedNames != null) {
            for (String name : loadedNames) {
                SkillCatalogs.Skill s = SkillCatalogs.find(skills, name);
                if (s == null || s.body() == null || s.body().isBlank() || !s.appliesTo(node)) {
                    continue;
                }
                parts.add(LOADED_SKILL_HEADING + s.name() + "\n" + s.body().strip());
            }
        }
        return String.join("\n\n", parts);
    }

    /** 목록 없이 — 당길 수 없는 node 가 받는 값이고, 관측·테스트가 보는 값이다. */
    public static String withLoadedSkills(List<CustomMemory> memories, NodeType node,
                                          List<SkillCatalogs.Skill> skills,
                                          Set<String> loadedNames) {
        return assemble(memories, node, "", skills, loadedNames);
    }

    /**
     * 우선순위 오름차순, 같으면 등록 순. 이 순서는 결정적이라 사용자가 결과를 보고 추론할 수 있다는
     * 것이 전부다 — 프롬프트는 이 서열을 설명하지 않는다.
     */
    private static final Comparator<AgentCustomContext> ORDER =
            Comparator.comparingInt((AgentCustomContext c) -> c.getPriority() == null ? 0 : c.getPriority())
                    .thenComparing(AgentCustomContext::getId);

    /**
     * <b>산문을 덧붙이지 않는다.</b> 블록에 실리는 것은 등록된 본문과 그 머리·경계뿐이다 —
     * 무엇을 지시할 수 있는지, 두 층 중 어느 쪽이 우선인지 같은 말은 그렇게 말하고 싶은 사람이 자기
     * custom context에 쓴다. 시스템이 대신 선언하면 배포마다 다를 수 있는 정책이 코드에 박힌다.
     */
    private static String render(List<CustomMemory> applicable) {
        List<String> items = new ArrayList<>();
        for (CustomMemory item : applicable) {
            // 이름은 싣지 않는다 — 관리용 라벨이지 지시가 아니다. 경계를 남기는 이유는 여럿이면
            // 본문이 이어붙어 한 덩어리로 읽히기 때문이다. 본문은 들여쓰지 않는다 — 저작자가 쓴 md 그대로다.
            items.add(item.body().strip());
        }
        if (items.isEmpty()) {
            return "";
        }
        return HEADING + "\n" + String.join(SEPARATOR, items);
    }

    /** 실패하면 빈 map — 본문을 못 읽은 항목만 빠지고 질의는 그대로 간다. */
    private Map<String, String> readBodies(List<AgentCustomContext> items) {
        List<String> ids = items.stream()
                .filter(c -> c.getBody() == null)
                .map(c -> String.valueOf(c.getId()))
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        try {
            return textStoreService.readBatch(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, ids, BODY_FIELD);
        } catch (Exception e) {
            log.warn("[AgentCustomContext] 본문 읽기 실패 — 본문이 필요한 항목 제외: ids={}", ids, e);
            return Map.of();
        }
    }

    private static List<Map.Entry<AgentCustomContext, String>> withBodies(
            List<AgentCustomContext> pool, AgentCustomContextKind kind, Map<String, String> bodies) {
        List<Map.Entry<AgentCustomContext, String>> out = new ArrayList<>();
        for (AgentCustomContext c : pool.stream().filter(x -> x.getKind() == kind).sorted(ORDER).toList()) {
            String body = bodyOf(c, bodies);
            if (body != null && !body.isBlank()) {
                out.add(Map.entry(c, body));
            }
        }
        return out;
    }

    private static String bodyOf(AgentCustomContext item, Map<String, String> bodies) {
        return item.getBody() != null ? item.getBody() : bodies.get(String.valueOf(item.getId()));
    }

    private static List<String> describe(List<CustomMemory> items) {
        return items.stream()
                .map(m -> m.nodes() == null || m.nodes().isEmpty() ? m.title() : m.title() + m.nodes())
                .toList();
    }
}
