package com.daquv.quvi.service.agentcustomcontext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticContextRenameCascade;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.Utf8Text;
import com.daquv.quvi.service.user.UserDeletionParticipant;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * universe 소유 custom context 의 편집 표면. user 소유 항목은 quring 이 같은 표에 쓰고 읽는다 — 여기서는 계정 삭제의
 * 정리만 닿고, id 로 고치는 길은 모두 {@link #require} 를 지나 user 소유 행을 없는 것으로 본다.
 *
 * <p>상한은 <b>등록 시점에 거부</b>한다 — 초과분을 조용히 잘라 싣지 않는다. 잘라 실으면 사용자는
 * 방금 등록한 것이 왜 안 먹는지 알 방법이 없다. 개수는 status 를 보지 않는다: 끄기로는 자리가
 * 비지 않고 삭제해야 빈다.
 *
 * <p>소유와 kind 는 <b>생성 시점에만 정해지고 수정으로 바뀌지 않는다.</b>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentCustomContextService implements UserDeletionParticipant {

    // 공개 Agent Skills 규격의 description 상한 — 이보다 빡빡하면 다른 곳에서 쓰던 skill 을 옮겨 올 때 적용 조건을 줄여야 한다.
    public static final int MAX_DESCRIPTION_LENGTH = 1024;
    // 컬럼 폭과 같은 바이트 수 — Oracle VARCHAR2 는 바이트로 세므로 글자 수로만 재면 한글 이름이나 4바이트 문자가
    // 많은 적용 조건이 저장에서 터진다.
    public static final int MAX_DESCRIPTION_BYTES = 4000;
    public static final int MAX_TITLE_BYTES = 200;

    /** universe 소유 본문 상한 — 프롬프트 조각이 들어갈 크기. */
    public static final int MAX_UNIVERSE_BODY_LENGTH = 8000;

    private static final String BODY_FIELD = "body";

    private static final String NO_LOADING_NODE = "실릴 node 가 없습니다 — 고른 agent 에서 custom context 를 받는 node 를 하나 이상 골라주세요"
            + "(전에 고른 node 가 더 이상 없는 node 라면 다시 골라야 합니다). 적용을 멈추려면 끄기를 쓰세요.";

    /** diff 의 활성 상태 값 — 운영자가 diff 화면에서 그대로 읽는 문자열이다. */
    private static final String STATUS_ON = "ACTIVE";
    private static final String STATUS_OFF = "DEACTIVE";

    public static String statusValue(boolean active) {
        return active ? STATUS_ON : STATUS_OFF;
    }

    private final AgentCustomContextRepository agentCustomContextRepository;
    private final TextStoreService textStoreService;
    private final SettingService settingService;
    private final ContextVersionResolver versionResolver;
    private final VersionWriteGuard versionWriteGuard;
    private final CustomContextScopes scopes;
    private final SemanticNamespace semanticNamespace;
    // ObjectProvider 인 이유: cascade 가 Semantic Layer 쪽을 거쳐 이 서비스로 되돌아온다(다른 항목의 본문 저장).
    private final ObjectProvider<SemanticContextRenameCascade> semanticContextRenames;

    // 운영자 화면의 쓰기 — 검사를 진입점이 아니라 여기서 한다: 진입점이 늘 때마다 복제하면 언젠가 하나가 빠진다.
    private AgentCustomContext requireManageable(Long id) {
        AgentCustomContext item = require(id);
        AuthContext.requireUniverseAdminAccess();
        return item;
    }

    /** @param versionId {@code null} 이면 현재 행위자의 active main */
    @Transactional(readOnly = true)
    public List<AgentCustomContext> list(Long versionId) {
        List<AgentCustomContext> items = agentCustomContextRepository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
                versionResolver.resolve(versionId), AgentCustomContextOwnerType.UNIVERSE);
        if (items.isEmpty()) {
            return List.of();
        }
        // 이 목록을 보는 쪽(화면·콘솔 agent)은 본문을 곧바로 이어서 쓴다.
        Map<String, String> bodies = textStoreService.readBatch(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                items.stream().map(r -> String.valueOf(r.getId())).toList(), BODY_FIELD);
        items.forEach(r -> r.setBody(bodies.get(String.valueOf(r.getId()))));
        attachScopes(items);
        return items;
    }

    private void attachScopes(List<AgentCustomContext> items) {
        Map<Long, CustomContextScope> byId = scopes.byId(items);
        items.forEach(r -> attach(r, byId.getOrDefault(r.getId(), CustomContextScope.defaults())));
    }

    private static void attach(AgentCustomContext item, CustomContextScope scope) {
        item.setAgentTypes(scope.agentTypes());
        item.setNodes(scope.nodes());
    }

    /**
     * 항목이 실릴 자리(agent·node)를 바꾼다. 두 값은 한 저장소에 함께 살아 함께 검사한다 — agent 를 좁히면서
     * 그 agent 의 node 를 남겨 두는 조합은 여기서 거부된다.
     *
     * @param agentTypes {@code null} 이면 지금 값 그대로. 빈 집합은 거부된다
     * @param nodes {@code null} 이면 지금 값 그대로. 빈 집합은 거부된다 — 어디에도 안 실리는 항목은 "꺼짐" 과 구분되지
     *              않는 두 번째 끄기가 된다
     */
    @Transactional
    public void updateScope(Long id, Set<AgentType> agentTypes, Set<NodeType> nodes) {
        place(requireManageable(id), agentTypes, nodes);
    }

    private void place(AgentCustomContext item, Set<AgentType> agentTypes, Set<NodeType> nodes) {
        CustomContextScope current = scopes.of(item);
        if (agentTypes != null) {
            requireAgentTypes(agentTypes);
        }
        CustomContextScope next = new CustomContextScope(
                agentTypes != null ? agentTypes : current.agentTypes(),
                nodes != null ? nodes : current.nodes());
        requireScopeFits(item.getKind(), next);
        if (becomesCitable(item, current, next)) {
            requireFreeOfSemanticLayer(item.getVersionId(), item.getTitle());
        }
        scopes.set(item, next);
        // 켜진 memory 와 겹쳐도 여기서 끄지 않는다 — 화면이 경고하고, 무엇을 끌지는 그 branch 를 고치는 운영자가 고른다.
        attach(item, next);
    }

    private static void requireAgentTypes(Set<AgentType> agentTypes) {
        if (agentTypes == null || agentTypes.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "agentTypes 를 하나 이상 골라주세요. 적용을 멈추려면 끄기를 쓰세요.");
        }
        List<String> unloadable = agentTypes.stream()
                .filter(pt -> !CustomContextAgentTypes.loadable(pt))
                .map(Enum::name)
                .toList();
        if (!unloadable.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "custom context 를 받는 node 가 없는 agent 입니다: " + String.join(", ", unloadable)
                            + ". 고를 수 있는 것: " + Arrays.stream(AgentType.values())
                                    .filter(CustomContextAgentTypes::loadable)
                                    .map(Enum::name)
                                    .collect(Collectors.joining(", ")));
        }
    }

    /**
     * 실릴 node 는 하나 이상이고, 고른 agent 의, 주입 자리를 선언한 node 여야 한다. skill 은 고른 node 중 당길 수
     * 있는 것이 하나는 있어야 한다 — 없으면 그 skill 은 목록에 서지 못해 영영 load 되지 않는데, 그 실패는 침묵이다.
     *
     * <p>빈 node 를 "그 agent 의 node 전부" 로 받아 주지 않는다 — 한 단계를 위한 지시가 다른 단계에서 규칙으로 읽히는
     * 것이 이 축을 둔 이유인데, 기본값이 전부면 고르지 않은 사람에게 그 함정이 그대로 열린다.
     */
    private static void requireScopeFits(AgentCustomContextKind kind, CustomContextScope scope) {
        // 저장분이 든 이름 중 코드에 없는 node 는 읽을 때 빠진다 — 그것만 고른 항목도 여기서 비어 보인다.
        if (scope.nodes().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    NO_LOADING_NODE);
        }
        Set<NodeType> effective = scope.effectiveNodes();
        List<String> misplaced = scope.nodes().stream()
                .filter(node -> !effective.contains(node))
                .map(Enum::name)
                .toList();
        if (!misplaced.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "고른 agent 에서 custom context 를 받지 않는 node 입니다: " + String.join(", ", misplaced)
                            + ". node 는 agentTypes 에 든 agent 의, 주입 자리가 있는 node 여야 합니다.");
        }
        if (kind == AgentCustomContextKind.SKILL && !scope.canPull()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "고른 node 중 skill 을 당길 수 있는(tool 을 부르는) node 가 없습니다 — 그 skill 은 목록에 서지 못해"
                            + " 불려 오지 않습니다. 당길 수 있는 node 를 포함하거나 memory 로 등록하세요.");
        }
    }

    /**
     * 등록 화면이 node 를 고르게 할 때 보여 줄 후보 — agent 마다 custom context 를 받는 node 와, 그 node 가 skill 을
     * 당길 수 있는지. node 를 이름으로 적지 않고 선언에서 유도하므로 node 가 늘면 따라 는다.
     */
    public static List<NodeOption> nodeOptions() {
        List<NodeOption> out = new ArrayList<>();
        for (AgentType pt : AgentType.values()) {
            for (NodeType node : CustomContextNodes.consuming(pt)) {
                out.add(new NodeOption(pt, node, node.getNodeName(), node.isToolCalling()));
            }
        }
        return out;
    }

    /** @param skillPull 이 node 가 skill 을 당길 수 있는가(tool 을 부르는 node). memory 는 어느 node 든 받는다 */
    public record NodeOption(AgentType agentType, NodeType nodeType, String nodeName, boolean skillPull) {}

    /**
     * 운영자가 등록한다 — 꺼진 채 태어나고 켜기가 별개 행위다.
     *
     * @param agentTypes 이 항목이 실릴 agent. {@code null} 이면 기본값({@code NL2SQL})
     * @param nodes 그 agent 안에서 실릴 node — 하나 이상. 비면 거부된다. node 를 묻지 않는 창구는
     *              {@link CustomContextNodes#consuming(Set)} 을 적어 넘긴다
     */
    @Transactional
    public AgentCustomContext create(AgentCustomContextKind kind, String title, String description,
                                     String body, Integer priority, Long versionId,
                                     Set<AgentType> agentTypes, Set<NodeType> nodes) {
        AuthContext.requireUniverseAdminAccess();
        return createResolved(kind, title, description, body, priority, versionId, agentTypes, nodes,
                AuthContext.getCurrentUserId(), CreateEntry.SCREEN);
    }

    /**
     * 설치 흐름 전용 진입 — <b>운영자 역할을 검사하지 않고</b> universe 소유로 등록한다. 나머지
     * 검사(이름 중복·본문 길이·version 쓰기 게이트)는 그대로 탄다.
     *
     * <p>이 진입이 안전한 것은 호출자가 <b>자기가 선 범위</b>에만 쓰기 때문이다(첫 조립). 그 범위의
     * 소유자는 그 사람 하나이고, 역할 검사가 막으려는 것은 "남의 범위에 전원이 읽는 지시를 심는 것"
     * 인데 여기엔 남이 없다. 그 계약은 {@code versionId} 가 호출자의 Universe 것인지 이 메서드가 직접
     * 재서 지탱한다 — 다른 Universe 의 version 이면 거절한다.
     *
     * @throws BusinessException {@code versionId} 가 호출자의 Universe 것이 아니거나 호출자에게 Universe 가 없을 때
     */
    @Transactional
    public AgentCustomContext createForOwnUniverseTrusted(AgentCustomContextKind kind, String title,
                                                          String body, Long versionId) {
        Long own = settingService.universeIdOf(AuthContext.getCurrentUserId());
        if (own == null || !own.equals(versionResolver.universeOf(versionId))) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "자기 Universe 의 version 에만 쓸 수 있습니다.");
        }
        // 설치 화면은 node 를 묻지 않는다 — 질의 agent 에서 받는 node 전부를 값으로 적는다(빈 값은 거부된다).
        Set<AgentType> agents = CustomContextAgentTypes.defaults();
        return createResolved(kind, title, null, body, 0, versionId, agents, CustomContextNodes.consuming(agents),
                AuthContext.getCurrentUserId(), CreateEntry.SCREEN);
    }

    /**
     * 콘솔 agent 툴 표면 전용 진입 — universe 소유로 등록하고 <b>켜진 채로</b> 만든다. 역할을
     * 검사하지 않는 이유는 {@link #updateContentTrusted} 와 같다(툴 스레드에는 SecurityContext 가 없다). 나머지
     * 검사(이름 중복·본문 길이·version 쓰기 게이트)는 그대로 탄다.
     *
     * <p>memory 는 같은 version 에서 {@code agentTypes} 가 겹치는 켜진 memory 가 있으면 거부한다 — 켜는
     * 순간 그쪽이 꺼지는데(memory 는 node 마다 하나), 그 결정을 agent 가 내리지 않게 한다.
     *
     * @param createdBy 인증된 행위자({@code quvi_user} PK)
     * @param agentTypes {@code null} 이면 기본값({@code NL2SQL})
     * @param nodes 그 agent 안에서 실릴 node — 하나 이상. 비면 거부된다
     */
    @Transactional
    public AgentCustomContext createUniverseForConsoleTrusted(AgentCustomContextKind kind, String title,
                                                              String description, String body, Long versionId,
                                                              Set<AgentType> agentTypes,
                                                              Set<NodeType> nodes,
                                                              String createdBy) {
        return createResolved(kind, title, description, body, 0, versionId, agentTypes, nodes, createdBy, CreateEntry.QUVIBOT);
    }

    /** 등록이 들어온 창구 — 켜진 채 태어나는지와 같은 node 의 켜진 memory 를 어떻게 다루는지가 이것 하나로 정해진다. */
    private enum CreateEntry {
        // 운영자 화면·설치·Semantic Context: 꺼진 채 태어나고 켜기가 별개 행위다.
        SCREEN,
        // 콘솔 agent: 켜진 채 태어난다 — 꺼진 것은 그 agent 의 목록에 없어 만든 뒤 보지도 고치지도 못하고 branch
        // 테스트에도 실리지 않는다. 대신 겹치는 켜진 memory 가 있으면 거부한다 — 그 memory 를 끄는 결정을 agent 가 내리지 않게.
        QUVIBOT,
        // import: 파일이 실어 온 켜짐 그대로 — 켜진 채 오면 다른 켜기와 같이 같은 node 의 켜진 memory 를 끈다. 거부하지는
        // 않는다: 파일 하나가 그 항목 때문에 멈추지 않게. merge 와 다른 것은 파일에 그 memory 의 꺼짐이 실려 있지 않아서다.
        IMPORT_ACTIVE,
        IMPORT_DEACTIVE;

        static CreateEntry imported(boolean active) {
            return active ? IMPORT_ACTIVE : IMPORT_DEACTIVE;
        }

        boolean bornActive() {
            return this == QUVIBOT || this == IMPORT_ACTIVE;
        }

        boolean rejectsActiveRival() {
            return this == QUVIBOT;
        }

        boolean deselectsOverlapping() {
            return this == IMPORT_ACTIVE;
        }
    }

    private AgentCustomContext createResolved(AgentCustomContextKind kind, String title,
                                              String description, String body, Integer priority,
                                              Long versionId, Set<AgentType> agentTypes,
                                              Set<NodeType> nodes,
                                              String createdBy, CreateEntry entry) {
        if (agentTypes != null) {
            requireAgentTypes(agentTypes);
        }
        CustomContextScope scope = new CustomContextScope(agentTypes, nodes);
        requireScopeFits(kind, scope);
        String normalizedTitle = normalizeTitle(title);
        validate(kind, normalizedTitle, description, body);
        Long scopeVersionId = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(scopeVersionId);
        requireUniqueTitle(scopeVersionId, normalizedTitle, null);
        requireNotProductSkillName(kind, normalizedTitle);
        if (kind == AgentCustomContextKind.SKILL && SemanticContexts.isItem(AgentCustomContextOwnerType.UNIVERSE, scope)) {
            requireFreeOfSemanticLayer(scopeVersionId, normalizedTitle);
        }

        if (entry.rejectsActiveRival() && kind == AgentCustomContextKind.MEMORY) {
            List<String> rivals = activeOverlappingMemories(scopeVersionId, scope, null)
                    .stream().map(AgentCustomContext::getTitle).toList();
            if (!rivals.isEmpty()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "같은 Node 에 이미 켜진 Memory 가 있습니다: " + String.join(", ", rivals)
                                + ". Memory 는 Node 마다 하나만 켜집니다 — 새로 만들지 말고 그 Memory 본문에 덧붙이거나,"
                                + " 겹치지 않는 Node 만 고르세요.");
            }
        }

        AgentCustomContext saved = agentCustomContextRepository.saveAndFlush(AgentCustomContext.builder()
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .versionId(scopeVersionId)
                .kind(kind)
                .title(normalizedTitle)
                .description(kind == AgentCustomContextKind.SKILL ? description : null)
                .priority(priority != null ? priority : 0)
                .status(entry.bornActive()
                        ? AgentCustomContextStatus.ACTIVE
                        : AgentCustomContextStatus.DEACTIVE)
                .createdBy(createdBy)
                .build());

        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(saved.getId()),
                BODY_FIELD, body);
        saved.setBody(body);
        // 언제나 적는다 — 키가 이름이라, 지워진 옛 항목과 이름이 같으면 그 값을 물려받는다.
        attach(saved, scope);
        scopes.set(saved, scope);
        // 꺼진 채 태어나거나(운영자 화면) 겹치면 위에서 거부되므로(콘솔 agent) 켜진 채 오는 import 만 여기서 끈다.
        saved.setDeselectedByThis(entry.deselectsOverlapping() ? deselectOverlappingMemories(saved, scope) : List.of());
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        deleteItem(requireManageable(id));
    }

    /** 콘솔 agent 툴 표면 전용 — 역할을 검사하지 않는다. 계약은 {@link #updateContentTrusted} 와 같다. */
    @Transactional
    public void deleteTrusted(Long id) {
        deleteItem(require(id));
    }

    private void deleteItem(AgentCustomContext item) {
        requireWritable(item);
        scopes.remove(item);
        textStoreService.deleteByEntity(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(item.getId()));
        agentCustomContextRepository.delete(item);
    }

    // ─── 편집 ───

    /**
     * 본문과 적용 조건을 고친다.
     *
     * <p>대상 행이 쓰기 가능한 version 에 있어야 한다 — active main 은 직접 못 고치고
     * Branch 를 파서 고친 뒤 merge 한다. prompt/tool/response format 과 같은 규율이고, 이것을 고치는
     * 주체가 콘솔의 agent 이므로 더 그렇다.
     *
     * @param description skill 의 적용 조건. memory 면 무시된다
     */
    @Transactional
    public void updateContent(Long id, String body, String description) {
        updateContent(id, null, body, description);
    }

    /** @param newTitle {@code null} 이면 이름을 그대로 둔다 */
    @Transactional
    public void updateContent(Long id, String newTitle, String body, String description) {
        applyEdit(requireManageable(id), newTitle, body, description);
    }

    /**
     * 콘솔 agent 툴 표면 전용 진입 — 역할을 검사하지 않는다: 툴은 풀 스레드에서 돌아 SecurityContext 가
     * 없고, 거기서 {@code AuthContext} 를 부르면 실제 권한과 무관하게 실패한다. 그 id 는 {@link #list} 가 돌려준 것이어야
     * 한다 — 부른 사람이 이 도구를 쓸 수 있는지는 도구의 문이 먼저 잰다.
     */
    @Transactional
    public void updateContentTrusted(Long id, String body, String description) {
        updateContentTrusted(id, null, body, description);
    }

    /**
     * {@link #updateContentTrusted(Long, String, String)} 에 이름 바꾸기를 더한 것. 계약도 같다.
     *
     * @param newTitle {@code null} 이면 이름을 그대로 둔다
     */
    @Transactional
    public void updateContentTrusted(Long id, String newTitle, String body, String description) {
        applyEdit(require(id), newTitle, body, description);
    }

    /**
     * rename cascade 가 본문 속 인용만 새 이름으로 고쳐 쓴다. 편집이 아니라 상한·필수값을 다시 재지 않는다 — 적용 조건과
     * 본문의 나머지는 앞선 등록이 받은 그대로라, 다시 재면 아무도 건드리지 않은 글 때문에 이름 바꾸기가 통째로 막힌다.
     */
    @Transactional
    public void rewriteCitedBody(Long id, String body) {
        AgentCustomContext item = require(id);
        requireWritable(item);
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(id), BODY_FIELD, body);
    }

    private void applyEdit(AgentCustomContext item, String newTitle, String body, String description) {
        requireWritable(item);
        requireLoadsSomewhere(item);
        validateBody(body);
        boolean skill = item.getKind() == AgentCustomContextKind.SKILL;
        if (skill) {
            validateDescription(description);
        }
        String title = item.getTitle();
        if (newTitle != null) {
            String normalized = normalizeTitle(newTitle);
            if (!normalized.equals(title)) {
                requireRenamable(item, normalized);
                SemanticContextRenameCascade renames = semanticContextRenames.getIfAvailable();
                if (renames != null && renames.rewriteCitations(item, normalized)) {
                    body = SemanticContextRenameCascade.renameInBody(body, title, normalized);
                }
                // agentTypes 는 universe 쪽에서 이름이 키라 지금 이름으로 읽어 새 이름에 적는다.
                scopes.carry(item, normalized);
                title = normalized;
            }
        }
        textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                String.valueOf(item.getId()), BODY_FIELD, body);
        item.update(title, skill ? description : null, item.getPriority());
        agentCustomContextRepository.saveAndFlush(item);
    }

    /**
     * 적어 둔 실릴 node 가 모두 읽지 못하는 이름이면(은퇴한 node 만 고른 항목) 그 항목은 어디에도 실리지 않는다 — 본문·이름·적용
     * 조건만 고쳐도 거부해야 사람이 고친 것이 실린다고 믿지 않는다(ACC-I21). 값이 아예 없는 옛 항목은 기본 자리로 채워 읽으므로
     * 여기 걸리지 않는다.
     */
    private void requireLoadsSomewhere(AgentCustomContext item) {
        String stored = scopes.storedNodes(List.of(item)).get(item.getId());
        if (scopes.of(item).nodes().isEmpty() && !CustomContextNodes.unset(stored)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    NO_LOADING_NODE);
        }
    }

    private void requireRenamable(AgentCustomContext item, String title) {
        if (title.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이름을 입력해주세요.");
        }
        requireTitleFits(title);
        requireUniqueTitle(item.getVersionId(), title, item.getId());
        if (item.getKind() == AgentCustomContextKind.SKILL && SemanticContexts.isItem(item, scopes.of(item))) {
            requireFreeOfSemanticLayer(item.getVersionId(), title);
        }
        requireNotProductSkillName(item.getKind(), title);
    }

    // 제품 skill 과 이름이 겹친 custom skill 은 목록에 실리지 않는다 — 받아 두면 켜진 채로 안 실린다. 그래서 등록과 rename 이
    // 같은 자리에서 거부한다. 업그레이드로 뒤늦게 겹친 것은 notLoading 이 PRODUCT_SKILL_NAME 으로 알린다.
    private static void requireNotProductSkillName(AgentCustomContextKind kind, String title) {
        if (kind == AgentCustomContextKind.SKILL && ProductSkills.owns(title)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "제품 skill 과 같은 이름입니다: " + title + " — 같은 이름의 custom skill 은 실리지 않습니다.");
        }
    }

    // Semantic Context Skill 은 [[이름]] 인용의 대상이라 그 version 의 Expression·Join·테이블과 이름을 나눠 갖지 못한다 —
    // 겹치면 인용이 어느 쪽인지 갈린다. 이미 겹쳐 저장된 것은 인용 찾는 순서가 가른다(Expression·Join 이 먼저).
    private void requireFreeOfSemanticLayer(Long versionId, String title) {
        Set<SemanticNamespace.Holder> holders = semanticNamespace.holders(versionId, title);
        holders.remove(SemanticNamespace.Holder.SKILL);
        if (!holders.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Semantic Layer 의 " + SemanticNamespace.labels(holders) + " 이름과 같습니다: " + title
                            + " — [[" + title + "]] 인용이 어느 쪽인지 갈립니다. 다른 이름을 붙여주세요.");
        }
    }

    // 실릴 자리를 바꿔 처음 Semantic Context Skill 이 되는 것 — 그때부터 인용의 대상이다.
    private static boolean becomesCitable(AgentCustomContext item, CustomContextScope current, CustomContextScope next) {
        return item.getKind() == AgentCustomContextKind.SKILL
                && !SemanticContexts.isItem(item, current) && SemanticContexts.isItem(item, next);
    }

    /**
     * memory 의 켜기는 <b>고르기</b>다 — 같은 범위에서 agent 가 겹치는 다른 memory 가 꺼진다. skill 은
     * 각각 켜고 끈다.
     *
     * @return 이 호출로 꺼진 다른 memory 의 이름. 화면이 그것을 말해야 사용자가 무엇이 바뀌었는지 안다
     */
    @Transactional
    public List<String> setActive(Long id, boolean active) {
        return turn(requireManageable(id), active);
    }

    private List<String> turn(AgentCustomContext item, boolean active) {
        requireWritable(item);
        if (active && item.getKind() == AgentCustomContextKind.MEMORY) {
            requireNoSemanticContextTurnedOff(item);
        }
        item.setActive(active);
        agentCustomContextRepository.saveAndFlush(item);
        return active ? deselectOverlappingMemories(item, scopes.of(item)) : List.of();
    }

    // Semantic Context 의 켜고 끄기는 Semantic Layer 화면 한 곳이다 — Agent 에서 다른 memory 를 켜다 겹쳐 그것이 꺼지면
    // 한 항목을 쓰는 자리가 둘이 된다. Semantic Context 쪽이 반대 방향을 거부하는 것(setSemanticContextActive)과 맞선다.
    private void requireNoSemanticContextTurnedOff(AgentCustomContext item) {
        CustomContextScope scope = scopes.of(item);
        if (SemanticContexts.isItem(item, scope)) {
            return;
        }
        List<AgentCustomContext> rivals = activeOverlappingMemories(item.getVersionId(), scope, item.getId());
        Map<Long, CustomContextScope> rivalScopes = scopes.byId(rivals);
        List<String> semanticContexts = rivals.stream()
                .filter(r -> SemanticContexts.isItem(r, rivalScopes.get(r.getId())))
                .map(AgentCustomContext::getTitle)
                .toList();
        if (!semanticContexts.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "켜면 같은 node 의 Semantic Context memory 가 꺼집니다: " + String.join(", ", semanticContexts)
                            + ". Semantic Context 는 Semantic Layer 의 Semantic Context 탭에서 끕니다.");
        }
    }

    // ─── Semantic Context 밖의 Universe 소유 — 확인 카드의 창구 ───
    // 운영자 역할을 보지 않는다 — Universe Admin 은 Agent 화면을 여는 문이고, universe 소유 쓰기의 판정은 version 쓰기
    // 게이트(Semantic Layer Editor·살아 있는 Branch)다. 그 화면을 못 여는 Semantic Layer Editor 가 켜고 끄고 자리를 옮기는
    // 문은 이 카드뿐이라, requireManageable 을 타면 그 사람에게 문이 없다.

    @Transactional
    public List<String> setUniverseItemActive(Long id, Long versionId, boolean active) {
        return turn(requireUniverseItem(id, versionId), active);
    }

    /** {@link #updateScope} 와 같은 계약이다. */
    @Transactional
    public void updateUniverseItemScope(Long id, Long versionId, Set<AgentType> agentTypes,
                                                Set<NodeType> nodes) {
        place(requireUniverseItem(id, versionId), agentTypes, nodes);
    }

    // id 하나로 지목하면 다른 version 의 행이나 개인 항목에도 닿는다 — 요청이 선 version 의 universe 소유 행이어야 한다.
    private AgentCustomContext requireUniverseItem(Long id, Long versionId) {
        AgentCustomContext item = require(id);
        if (item.getOwnerType() != AgentCustomContextOwnerType.UNIVERSE
                || versionId == null || !versionId.equals(item.getVersionId())) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        requireWritable(item);
        if (SemanticContexts.isItem(item, scopes.of(item))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Semantic Context 는 Semantic Layer 의 Semantic Context 탭에서 고칩니다.");
        }
        return item;
    }

    // ─── Semantic Context — Semantic Layer 를 쓰는 사람의 창구 ───
    // 운영자 역할을 보지 않는다. 대신 닿는 것을 Semantic Context 항목으로 좁힌다 — 고치기 전에도 뒤에도 그 항목이어야
    // 한다. 사람의 판정은 universe 소유 쓰기가 모두 지나는 version 쓰기 게이트(Semantic Layer Editor·살아 있는 Branch)다.
    // 그 밖의 검사(상한·필수값·이름·rename cascade)는 운영자 창구와 같은 길을 탄다.

    /** 실릴 자리에 NL2SQL·SQL_AGENT 를 더해 등록한다 — 고른 것은 그 위에 얹히는 node 다. 꺼진 채 태어난다. */
    @Transactional
    public AgentCustomContext createSemanticContext(AgentCustomContextKind kind, String title, String description,
                                                    String body, Integer priority, Long versionId,
                                                    Set<AgentType> agentTypes, Set<NodeType> nodes) {
        Set<AgentType> agents = union(agentTypes == null ? CustomContextAgentTypes.defaults() : agentTypes,
                AgentType.NL2SQL);
        Set<NodeType> at = union(nodes == null ? CustomContextNodes.none() : nodes, NodeType.SQL_AGENT);
        return createResolved(kind, title, description, body, priority, versionId, agents, at,
                AuthContext.getCurrentUserId(), CreateEntry.SCREEN);
    }

    /**
     * 본문·이름·적용 조건과 실릴 자리를 한 번에 고친다. 실릴 자리를 먼저 적는다 — 이름을 바꾸면 그 값이 새 이름으로 옮겨 간다.
     *
     * @param body {@code null} 이면 본문·이름·적용 조건을 그대로 둔다. 주면 {@code description} 도 그 값이 된다(skill)
     * @param agentTypes {@code null} 이면 그대로
     * @param nodes {@code null} 이면 그대로
     */
    @Transactional
    public void editSemanticContext(Long id, Long versionId, String newTitle, String body, String description,
                                    Set<AgentType> agentTypes, Set<NodeType> nodes) {
        AgentCustomContext item = requireSemanticContext(id, versionId);
        if (body == null && agentTypes == null && nodes == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "고칠 것이 없습니다 — body 나 agentTypes·nodes 를 넘겨주세요.");
        }
        if (agentTypes != null || nodes != null) {
            if (agentTypes != null) {
                requireAgentTypes(agentTypes);
            }
            CustomContextScope current = scopes.of(item);
            CustomContextScope next = new CustomContextScope(
                    agentTypes != null ? agentTypes : current.agentTypes(),
                    nodes != null ? nodes : current.nodes());
            requireScopeFits(item.getKind(), next);
            if (!SemanticContexts.isItem(item, next)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "NL2SQL 의 sqlAgent 를 빼면 Semantic Context 가 아니게 됩니다 — 이 화면에서는 뺄 수 없습니다."
                                + " sqlAgent 밖에만 실을 지시는 Agent 에서 따로 등록하세요.");
            }
            scopes.set(item, next);
        }
        if (body != null) {
            applyEdit(item, newTitle, body, description);
        }
    }

    /**
     * 계약: memory 를 켜서 Semantic Context 가 아닌 켜진 memory 가 꺼지게 되면 거부한다 — 이 창구는 그것에 닿지 않는다.
     *
     * @return 이 호출로 꺼진 다른 memory(전부 Semantic Context)의 이름
     */
    @Transactional
    public List<String> setSemanticContextActive(Long id, Long versionId, boolean active) {
        AgentCustomContext item = requireSemanticContext(id, versionId);
        if (active && item.getKind() == AgentCustomContextKind.MEMORY) {
            List<AgentCustomContext> rivals = activeOverlappingMemories(item.getVersionId(), scopes.of(item), item.getId());
            Map<Long, CustomContextScope> rivalScopes = scopes.byId(rivals);
            List<String> outside = rivals.stream()
                    .filter(r -> !SemanticContexts.isItem(r, rivalScopes.get(r.getId())))
                    .map(AgentCustomContext::getTitle)
                    .toList();
            if (!outside.isEmpty()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "켜면 같은 node 의 memory 가 꺼집니다: " + String.join(", ", outside)
                                + ". Semantic Context 가 아니라 이 화면에서는 끌 수 없습니다 — Agent 에서 먼저 끄세요.");
            }
        }
        item.setActive(active);
        agentCustomContextRepository.saveAndFlush(item);
        return active ? deselectOverlappingMemories(item, scopes.of(item)) : List.of();
    }

    @Transactional
    public void deleteSemanticContext(Long id, Long versionId) {
        deleteItem(requireSemanticContext(id, versionId));
    }

    // id 하나로 지목하면 다른 version 의 행에도 닿는다 — 요청이 선 version 의 행이어야 한다.
    private AgentCustomContext requireSemanticContext(Long id, Long versionId) {
        AgentCustomContext item = require(id);
        if (versionId == null || !versionId.equals(item.getVersionId())) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        requireWritable(item);
        if (!SemanticContexts.isItem(item, scopes.of(item))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Semantic Context 항목이 아닙니다 — Universe 소유이고 NL2SQL 의 sqlAgent 에 실리는 것만 Semantic Layer"
                            + " 에서 고칩니다. 이 항목은 Agent 에서 고칩니다.");
        }
        return item;
    }

    private static <E extends Enum<E>> Set<E> union(Set<E> base, E extra) {
        Set<E> out = base.isEmpty() ? EnumSet.of(extra) : EnumSet.copyOf(base);
        out.add(extra);
        return out;
    }

    /**
     * 한 범위에서 켜진 memory 는 node 마다 하나다 — {@code chosen} 과 같은 node 에 실리는 다른 켜진 memory 를
     * 끈다. 겹치지 않는 것(질의용 하나, 운영자 bot 용 하나 · schemaLinking 용 하나, sqlAgent 용 하나)은 경쟁하지 않는다.
     *
     * <p><b>켤 때만 부른다 — 읽을 때가 아니라.</b> 읽는 쪽에서 하나로 자르면 여럿을 켜 둔 배포의
     * 지시가 업그레이드 직후 조용히 빠진다. merge 는 부르지 않는다: Branch 의 고르기가 이미 diff 에 두 상태 변경으로
     * 실려 있어, 거기서 강제하면 diff 에 없는 변경이 생긴다.
     */
    private List<String> deselectOverlappingMemories(AgentCustomContext chosen, CustomContextScope chosenScope) {
        if (chosen.getKind() != AgentCustomContextKind.MEMORY || !chosen.isActive()) {
            return List.of();
        }
        List<String> deselected = new ArrayList<>();
        for (AgentCustomContext sibling : activeOverlappingMemories(chosen.getVersionId(), chosenScope, chosen.getId())) {
            sibling.deactivate();
            agentCustomContextRepository.saveAndFlush(sibling);
            deselected.add(sibling.getTitle());
        }
        return deselected;
    }

    private List<AgentCustomContext> activeOverlappingMemories(Long versionId, CustomContextScope scope,
                                                               Long excludeId) {
        List<AgentCustomContext> siblings = agentCustomContextRepository
                .findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(versionId, AgentCustomContextOwnerType.UNIVERSE)
                .stream()
                .filter(r -> !r.getId().equals(excludeId))
                .filter(r -> r.getKind() == AgentCustomContextKind.MEMORY && r.isActive())
                .toList();
        if (siblings.isEmpty()) {
            return List.of();
        }
        Map<Long, CustomContextScope> stored = scopes.byId(siblings);
        return siblings.stream()
                .filter(r -> stored.get(r.getId()).overlaps(scope))
                .toList();
    }

    /**
     * universe 소유를 원본 version 에서 대상 version 으로 복사한다 — version 생성 시 1회.
     *
     * <p>개인 소유의 것은 복사하지 않는다: 사용자에 매달린 행이라 version 마다 사본을 두면
     * 같은 사람의 같은 선호가 version 수만큼 갈리고, merge 가 그 사본들을 서로 덮는다.
     */
    @Transactional
    public void forkToScope(Long srcVersionId, Long dstVersionId) {
        List<AgentCustomContext> items = agentCustomContextRepository
                .findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
                        srcVersionId, AgentCustomContextOwnerType.UNIVERSE);
        if (items.isEmpty()) {
            return;
        }
        Map<String, String> bodyByNewId = new HashMap<>();
        // 실릴 자리(agentTypes·nodes)는 여기서 옮기지 않는다 — version 의 배선에 이름이 키로 적혀 있어
        // WiringVersioning 의 fork 가 옮긴다.
        for (AgentCustomContext item : items) {
            AgentCustomContext copy = agentCustomContextRepository.saveAndFlush(AgentCustomContext.builder()
                    .versionId(dstVersionId)
                    .ownerType(item.getOwnerType())
                    .ownerKey(item.getOwnerKey())
                    .kind(item.getKind())
                    .title(item.getTitle())
                    .description(item.getDescription())
                    .priority(item.getPriority())
                    .status(item.getStatus())
                    .createdBy(item.getCreatedBy())
                    .build());
            String body = readBody(item.getId());
            if (body != null && !body.isEmpty()) {
                bodyByNewId.put(String.valueOf(copy.getId()), body);
            }
        }
        textStoreService.writeBatch(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, BODY_FIELD, bodyByNewId);
        log.info("universe custom context version 복사: {} -> {}, 건수={}", srcVersionId, dstVersionId, items.size());
    }

    /** version 삭제 시 그 version 의 universe 소유 항목과 본문을 함께 제거한다. */
    @Transactional
    public void deleteByScope(Long versionId) {
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "deleteByScope requires a version scope.");
        }
        List<AgentCustomContext> rows = agentCustomContextRepository.findByVersionId(versionId);
        if (rows.isEmpty()) {
            return;
        }
        rows.forEach(r -> textStoreService.deleteByEntity(
                TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(r.getId())));
        agentCustomContextRepository.deleteByVersionId(versionId);
    }

    // ─── diff / merge ───

    /**
     * 한 version 에서 본 universe 소유 전량 — diff 의 입력.
     *
     * <p>정체성은 {@code (ownerKey, title)} 이다. 행 id 는 version 마다 갈리므로 diff 가 쓸 수 없다 —
     * version 사이에서 항목을 맞추는 표면이라 저장소 id 를 노출하지 않는다.
     */
    @Transactional(readOnly = true)
    public List<ItemSnapshot> snapshotForDiff(Long versionId) {
        List<AgentCustomContext> items = agentCustomContextRepository
                .findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
                        versionResolver.resolve(versionId), AgentCustomContextOwnerType.UNIVERSE);
        if (items.isEmpty()) {
            return List.of();
        }
        // diff 는 화면이 기다리는 경로다 — 본문을 개수만큼 개별 조회하지 않는다.
        List<String> ids = items.stream().map(r -> String.valueOf(r.getId())).toList();
        Map<String, String> bodies = textStoreService.readBatch(
                TextStoreEntityType.AGENT_CUSTOM_CONTEXT, ids, BODY_FIELD);
        Map<Long, CustomContextScope> declared = scopes.byId(items);
        Map<Long, String> storedNodes = scopes.storedNodes(items);
        return items.stream()
                .map(r -> new ItemSnapshot(r.getOwnerKey(), r.getTitle(),
                        bodies.get(String.valueOf(r.getId())), r.isActive(), r.getDescription(),
                        r.getKind(), r.getPriority(),
                        CustomContextAgentTypes.format(declared.get(r.getId()).agentTypes()),
                        CustomContextNodes.portable(declared.get(r.getId()).nodes(), storedNodes.get(r.getId()))))
                .toList();
    }

    /**
     * @param description skill 의 적용 조건. memory 면 null
     * @param agentTypes {@code NL2SQL,BOT} 꼴. <b>custom context diff 는 이 값을 비교하지 않는다</b> — version 의
     *                      배선이라 diff·merge 는 배선 항목(WiringVersioning)으로 싣는다. export 가 싣기 위해 있다
     * @param kind Branch 에만 있는 항목을 대상 version 에 <b>다시 세우기</b> 위한 값 — 소유와 함께
     *             생성 시점에만 정해지므로 비교 대상이 아니다. priority 도 같다.
     * @param nodes {@code SCHEMA_LINKING,SQL_AGENT} 꼴. agentTypes 와 같은 축이다. 적혔는데 읽히는 이름이 없으면 저장된 글자
     *              그대로다({@link CustomContextNodes#portable})
     */
    public record ItemSnapshot(String ownerKey, String title, String body,
                               boolean active, String description,
                               AgentCustomContextKind kind, Integer priority,
                               String agentTypes, String nodes) {}

    /**
     * import 가 실어온 값을 이 version 에 반영한다.
     *
     * <p><b>행을 만들지는 않는다</b> — 그 version 에 매칭되는 행이 없으면 아무것도 하지 않고
     * {@code false} 를 돌려준다. payload 가 행을 만들 수 있으면 다른 배포에서 온 파일 하나가 이
     * 배포에 없던 지시를 새로 심는 경로가 된다. prompt/tool/response format 이 같은 정책을 쓴다.
     *
     * @param active {@code null} 이면 활성 상태를 건드리지 않는다
     * @param description {@code null} 이면 적용 조건을 건드리지 않는다
     * @param agentTypes {@code null} 이면 건드리지 않는다 — 이 칸이 없던 시절의 export 가 그렇다
     * @param nodes {@code null} 이면 건드리지 않는다. 빈 문자열(빈 값이 "전부" 를 뜻하던 시절의 export)은 그 agent 에서
     *              지금 받는 node 전부를 적는다 — 저장된 빈 값을 남기지 않는다
     * @return 매칭되는 행이 없으면 {@link ImportOutcome#NO_MATCH}. 상한·필수값·실릴 agent·node 에 걸리면 그 행을 건드리지 않고 사유를 싣는다
     */
    @Transactional
    public ImportOutcome importItem(String ownerKey, String title, String body,
                                    Boolean active, String description, String agentTypes, String nodes,
                                    Long versionId) {
        // 등록이 같은 이름으로 보는 것(titleTaken)과 같게 맞춘다 — DB 대조에 맡기면 collation 이 배포마다 답을 바꿔,
        // 대소문자만 다른 파일 항목이 어떤 배포에선 이 행을 덮고 다른 배포에선 같은 이름이라 거절되거나 매칭 없음 경고로 빠진다.
        String wanted = titleKey(title);
        AgentCustomContext item = agentCustomContextRepository.findByVersionId(versionResolver.resolve(versionId)).stream()
                .filter(c -> ownerKey.equals(c.getOwnerKey()) && wanted.equals(titleKey(c.getTitle())))
                .findFirst()
                .orElse(null);
        if (item == null) {
            return ImportOutcome.NO_MATCH;
        }
        boolean scopeGiven = (agentTypes != null && !agentTypes.isBlank()) || nodes != null;
        CustomContextScope current = scopeGiven ? scopes.of(item) : null;
        CustomContextScope next = scopeGiven ? new CustomContextScope(
                agentTypes != null && !agentTypes.isBlank()
                        ? CustomContextAgentTypes.parse(agentTypes) : current.agentTypes(),
                nodes != null ? CustomContextNodes.parseExported(nodes) : current.nodes()) : null;
        // 다른 등록과 같은 상한·필수값·이름이다 — 손으로 고친 파일이 상한을 넘는 본문을 프롬프트에 싣는 길이 되지 않게. 쓰기 전에 본다.
        String refused = unknownAgentTypeRefusal(agentTypes);
        if (refused == null && agentTypes != null && !agentTypes.isBlank()) {
            refused = unloadableAgentTypeRefusal(next.agentTypes());
        }
        if (refused == null) {
            refused = importRefusal(item, body, description);
        }
        CustomContextScope written = scopeGiven && nodes != null && CustomContextNodes.unset(nodes) ? next.filled() : next;
        if (refused == null && scopeGiven) {
            refused = scopeRefusal(item.getKind(), written);
        }
        if (refused == null && scopeGiven) {
            refused = citableNameRefusal(item, current, written);
        }
        if (refused != null) {
            return ImportOutcome.refused(refused);
        }
        if (body != null && !body.isEmpty()) {
            textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                    String.valueOf(item.getId()), BODY_FIELD, body);
        }
        if (scopeGiven) {
            // 그 version 의 배선에 적힌다 — Branch 에서 고친 배선이라 main 에는 PR 로만 오른다.
            // 채우는 것은 빈 값뿐이다 — 적혔는데 읽히는 node 가 없는 값을 채우면 어디에도 안 실리던 항목이 전부에 실린다.
            // 그 값은 글자 그대로 남긴다: 빈 값으로 적으면 적힌 적 없는 값이 되어 다음 채우기가 같은 일을 한다.
            if (nodes != null && CustomContextNodes.unset(nodes)) {
                scopes.set(item, next.filled());
            } else {
                scopes.setKeeping(item, next, nodes != null ? nodes : scopes.storedNodes(List.of(item)).get(item.getId()));
            }
        }
        boolean dirty = false;
        boolean turnedOn = false;
        if (active != null && active != item.isActive()) {
            item.setActive(active);
            dirty = true;
            turnedOn = active;
        }
        boolean skill = item.getKind() == AgentCustomContextKind.SKILL;
        if (skill && description != null && !description.equals(item.getDescription())) {
            item.update(item.getTitle(), description, item.getPriority());
            dirty = true;
        }
        if (dirty) {
            agentCustomContextRepository.saveAndFlush(item);
        }
        // 이미 켜져 있던 것은 고르기가 아니다 — 여럿이 켜진 채 있던 version 을 import 가 정리하지 않는다.
        return new ImportOutcome(true, null, turnedOn ? deselectOverlappingMemories(item, scopes.of(item)) : List.of());
    }

    /**
     * {@link #importItem} 의 결과. {@code refused} 가 있으면 매칭된 행을 건드리지 않았다. {@code deselected} 는 이 항목을
     * 켜서 꺼진 같은 node 의 다른 memory 이름이다.
     */
    public record ImportOutcome(boolean matched, String refused, List<String> deselected) {
        public static final ImportOutcome NO_MATCH = new ImportOutcome(false, null, List.of());

        static ImportOutcome refused(String reason) {
            return new ImportOutcome(true, reason, List.of());
        }
    }

    /** {@link #importMissingSemanticContext} 의 결과. {@code refused} 가 있으면 세우지 않았다. */
    public record ImportCreation(String refused, List<String> deselected) {

        static ImportCreation refused(String reason) {
            return new ImportCreation(reason, List.of());
        }
    }

    private String citableNameRefusal(AgentCustomContext item, CustomContextScope current, CustomContextScope next) {
        if (!becomesCitable(item, current, next)) {
            return null;
        }
        try {
            requireFreeOfSemanticLayer(item.getVersionId(), item.getTitle());
        } catch (BusinessException e) {
            return e.getMessage() + " — 반영하지 않았습니다";
        }
        return null;
    }

    /**
     * 읽는 쪽은 모르는 이름을 떨어뜨리고 빈 결과면 NL2SQL 로 채운다 — 다른 agent 용으로 적힌 지시가 질의 agent 에 실린다.
     * 그래서 import 는 모르는 이름이 든 항목을 반영하지 않는다(은퇴한 이름은 지금의 type 으로 읽힌다).
     *
     * @return 반영하지 않을 사유. 모르는 이름이 없으면 {@code null}
     */
    public static String unknownAgentTypeRefusal(String agentTypes) {
        if (agentTypes == null || agentTypes.isBlank()) {
            return null;
        }
        for (String token : agentTypes.split(",")) {
            if (!token.isBlank() && AgentType.fromStored(token).isEmpty()) {
                return "이 파일이 든 pipelineTypes 값을 이 version 의 quvi 가 모릅니다: " + token.trim() + " — 반영하지 않았습니다";
            }
        }
        return null;
    }

    // 읽기가 버리는 범위와 같다 — 다른 agent 와 함께 적힌 UTILITY(은퇴한 ANALYTICS 가 그렇게 읽힌다)는 읽을 때 빠지므로 받는다.
    // 그것만 남은 항목은 어디에도 안 실린다: 등록·편집이 거부하는, 끄기와 구분되지 않는 두 번째 끄기다.
    private static String unloadableAgentTypeRefusal(Set<AgentType> agentTypes) {
        if (agentTypes.stream().anyMatch(CustomContextAgentTypes::loadable)) {
            return null;
        }
        return "custom context 를 받는 node 가 없는 agent 뿐입니다: " + CustomContextAgentTypes.format(agentTypes)
                + " — 반영하지 않았습니다";
    }

    // 등록·편집과 같은 node 검사다. 읽히는 이름이 없는 값(은퇴한 node 뿐)은 예외로 받는다 — 그 값은 글자 그대로 옮겨
    // 원본에서도 어디에도 안 실리던 사실을 그대로 둔다. 여기서 거부하면 그 항목의 본문·켜짐까지 함께 들어오지 못한다.
    private static String scopeRefusal(AgentCustomContextKind kind, CustomContextScope scope) {
        if (scope.nodes().isEmpty()) {
            return null;
        }
        try {
            requireScopeFits(kind, scope);
        } catch (BusinessException e) {
            return e.getMessage() + " — 반영하지 않았습니다";
        }
        return null;
    }

    private static String importRefusal(AgentCustomContext item, String body, String description) {
        if (body != null && body.length() > MAX_UNIVERSE_BODY_LENGTH) {
            return "본문이 " + body.length() + "자라(상한 " + MAX_UNIVERSE_BODY_LENGTH + "자) 반영하지 않았습니다";
        }
        if (item.getKind() == AgentCustomContextKind.SKILL && description != null) {
            // 등록·편집과 같은 검사를 그대로 쓴다 — 상한을 따로 적으면 그쪽 기준(글자/바이트)이 바뀔 때 import 만 어긋난다.
            try {
                validateDescription(description);
            } catch (BusinessException e) {
                return e.getMessage() + " — 반영하지 않았습니다";
            }
        }
        return null;
    }

    /**
     * import 가 실어 온 값의 실릴 자리 — {@link #importItem} 이 저장분을 읽는 방식과 같다. 빈 {@code nodes}(그 칸이 "전부" 를
     * 뜻하던 시절의 export)는 그 agent 들이 지금 받는 node 전부다.
     *
     * @param nodes {@code null} 이면 node 가 없는 자리 — 어디에도 실리지 않는다
     */
    public static CustomContextScope importedScope(String agentTypes, String nodes) {
        CustomContextScope scope = new CustomContextScope(CustomContextAgentTypes.parse(agentTypes),
                nodes == null ? null : CustomContextNodes.parseExported(nodes));
        return nodes != null && CustomContextNodes.unset(nodes) ? scope.filled() : scope;
    }

    /**
     * import 가 이 version 에 없는 Semantic Context 항목을 Universe 소유로 세운다 — 파일의 본문·적용 조건·실릴 자리·켜짐 그대로.
     * 상한·필수값·이름 규칙은 다른 등록과 같고, 걸리면 세우지 않고 사유를 돌려준다(import 전체를 멈추지 않는다).
     *
     * <p>계약: 같은 이름의 행이 없음은 호출자가 {@link #importItem} 으로 먼저 확인한다. version 쓰기 게이트는 거절이
     * 아니라 예외다 — 그 version 에 쓸 수 없으면 import 전체가 쓸 수 없다.
     *
     * @return 세웠으면 {@code refused} 가 비고, 켜진 채 세워 꺼진 같은 node 의 memory 가 {@code deselected} 에 온다
     */
    @Transactional
    public ImportCreation importMissingSemanticContext(String title, AgentCustomContextKind kind, String body,
                                                       boolean active, String description,
                                                       CustomContextScope scope, Long versionId) {
        if (!SemanticContexts.isItem(AgentCustomContextOwnerType.UNIVERSE, scope)) {
            throw new IllegalArgumentException("not a Semantic Context scope: " + title);
        }
        Long target = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(target);
        if (body != null && body.length() > MAX_UNIVERSE_BODY_LENGTH) {
            return ImportCreation.refused("본문이 " + body.length() + "자라(상한 " + MAX_UNIVERSE_BODY_LENGTH
                    + "자) 새로 세우지 않았습니다");
        }
        AgentCustomContext created;
        try {
            created = createResolved(kind, title, description, body, 0, target, scope.agentTypes(), scope.nodes(),
                    AuthContext.getCurrentUserIdOrNull(), CreateEntry.imported(active));
        } catch (BusinessException e) {
            // 검사는 모두 쓰기 전에 끝난다 — 여기서 잡으면 아무것도 남지 않는다.
            return ImportCreation.refused(e.getMessage());
        }
        return new ImportCreation(null, created.getDeselectedByThis());
    }

    /**
     * merge 가 Branch 의 변경을 대상 version 에 적용한다.
     *
     * <p>세 상태가 모두 온다 — Branch 에서 만들거나 지운 항목(SL import 가 만든 것 포함)은 {@code ADDED}·{@code DELETED}
     * 로만 main 에 닿는다. {@code ADDED} 는 같은 이름이 비어 있을 때만 행을 세우고, 이미 있으면 값만 덮는다(다시 돌려도
     * 둘로 늘지 않는다). {@code DELETED} 는 행과 본문을 지운다. {@code MODIFIED} 인데 대상 행이 없으면 기록하고 건너뛴다.
     *
     * <p>역스냅샷을 남기지 않는다 — 직전 값은 직전 main 커밋의 행에 그대로 살아 있다.
     * 이 카테고리가 항목 단위 되돌리기와 rebase forward apply 에서 빠지던 이유가 여기서 사라진다.
     */
    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId) {
        String ownerKey = entry.getDescription();
        AgentCustomContext item = agentCustomContextRepository
                .findByVersionIdAndOwnerKeyAndTitle(targetVersionId, ownerKey, entry.getName())
                .orElse(null);

        if (entry.getStatus() == DiffStatus.DELETED) {
            if (item != null) {
                textStoreService.deleteByEntity(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                        String.valueOf(item.getId()));
                agentCustomContextRepository.delete(item);
            }
            return;
        }
        if (entry.getStatus() == DiffStatus.ADDED) {
            // 이미 같은 이름이 서 있으면 세우지 않고 값만 덮는다 — merge 를 두 번 돌려도
            // 같은 이름이 둘로 늘지 않아야 한다(이름은 소유자 안에서 유일하다).
            if (item == null) {
                item = insertFromDiff(entry, targetVersionId, ownerKey);
            }
        } else if (item == null) {
            log.warn("[AgentCustomContext] 적용 대상이 없다 — 건너뛴다: owner={}, title={}, versionId={}",
                    ownerKey, entry.getName(), targetVersionId);
            return;
        } else {
            String newKind = changedValue(entry, "kind");
            if (newKind != null && !newKind.equals(item.getKind().name())) {
                item = rebuildAsKind(item, AgentCustomContextKind.valueOf(newKind));
            }
        }

        String newBody = changedValue(entry, "body");
        if (newBody != null) {
            textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                    String.valueOf(item.getId()), BODY_FIELD, newBody);
        }
        boolean dirty = false;
        String newStatus = changedValue(entry, "status");
        if (newStatus != null) {
            item.setActive(STATUS_ON.equals(newStatus));
            dirty = true;
        }
        // "description" 이 아니라 "when" 이다 — DiffEntry.description 은 이 카테고리에서 ownerKey 를
        // 나르므로, 적용 조건은 필드명을 달리해 실린다(SlVersionDiffService).
        String newDescription = changedValue(entry, "when");
        if (newDescription != null) {
            item.update(item.getTitle(), newDescription, item.getPriority());
            dirty = true;
        }
        if (dirty) {
            agentCustomContextRepository.saveAndFlush(item);
        }
        log.info("custom context merge 적용: title={}, body={}, status={}, description={}",
                item.getTitle(), newBody != null, newStatus, newDescription != null);
    }

    /**
     * 같은 이름을 다른 kind 로 다시 만든 변경을 대상 version 에 옮긴다 — kind 는 수정으로 바뀌지 않으므로 행을 갈아 세운다. 본문·켜짐·
     * 우선순위는 옛 행의 것을 이어받고 바뀐 값은 호출자가 이어서 얹는다. 적용 조건은 skill 만 갖는다.
     */
    private AgentCustomContext rebuildAsKind(AgentCustomContext old, AgentCustomContextKind kind) {
        String id = String.valueOf(old.getId());
        String body = textStoreService.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, id, BODY_FIELD);
        textStoreService.deleteByEntity(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, id);
        agentCustomContextRepository.delete(old);
        agentCustomContextRepository.flush();
        AgentCustomContext rebuilt = agentCustomContextRepository.saveAndFlush(AgentCustomContext.builder()
                .versionId(old.getVersionId())
                .ownerType(old.getOwnerType())
                .ownerKey(old.getOwnerKey())
                .kind(kind)
                .title(old.getTitle())
                .description(kind == AgentCustomContextKind.SKILL ? old.getDescription() : null)
                .priority(old.getPriority())
                .status(old.getStatus())
                .build());
        if (body != null) {
            textStoreService.write(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(rebuilt.getId()),
                    BODY_FIELD, body);
        }
        return rebuilt;
    }

    /**
     * Branch 에만 있던 항목을 대상 version 에 세운다. 본문·활성 상태·적용 조건은 호출자가 이어서
     * 얹으므로 여기서는 <b>수정으로 바뀌지 않는 값</b>(소유·kind·priority)만 정한다.
     *
     * <p>쓰기 게이트를 타지 않는다 — merge 의 대상은 아직 ACTIVE 가 아닌 새 main 이라
     * {@code rejectIfNotWritable} 이 볼 것이 없다(VersionWriteGuard 의 merge 예외와 같은 자리).
     * 상한도 보지 않는다: Branch 에서 이미 통과한 집합이고, 여기서 거부하면 merge 가 절반만
     * 반영된 채 멈춘다.
     *
     * <p>{@code createdBy} 는 비운다 — 행을 세우는 주체는 사람이 아니라 merge 이고, 원저자는
     * wire 에 없다. {@code AuthContext} 를 읽으면 인증 주체 없이 도는 merge 경로에서 터진다.
     */
    private AgentCustomContext insertFromDiff(DiffEntry entry, Long targetVersionId, String ownerKey) {
        String kindValue = changedValue(entry, "kind");
        String priorityValue = changedValue(entry, "priority");
        return agentCustomContextRepository.saveAndFlush(AgentCustomContext.builder()
                .versionId(targetVersionId)
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(ownerKey != null ? ownerKey : AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(kindValue != null
                        ? AgentCustomContextKind.valueOf(kindValue) : AgentCustomContextKind.MEMORY)
                .title(entry.getName())
                .priority(priorityValue != null ? Integer.parseInt(priorityValue) : 0)
                .status(AgentCustomContextStatus.DEACTIVE)
                .build());
    }

    private static String changedValue(DiffEntry entry, String field) {
        if (entry.getChanges() == null) {
            return null;
        }
        for (FieldChange c : entry.getChanges()) {
            if (field.equals(c.getField())) {
                return c.getNewValue();
            }
        }
        return null;
    }

    private void requireWritable(AgentCustomContext item) {
        versionWriteGuard.rejectIfNotWritable(item.getVersionId());
    }

    private static void validateBody(String body) {
        if (body == null || body.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "내용을 입력해주세요.");
        }
        if (body.length() > MAX_UNIVERSE_BODY_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "내용은 " + MAX_UNIVERSE_BODY_LENGTH + "자까지 입력할 수 있습니다.");
        }
    }

    private static void validateDescription(String description) {
        if (description == null || description.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "skill 은 '언제 적용할까요'를 입력해야 합니다. 이 문장만으로 적용 여부를 판단합니다.");
        }
        if (description.codePointCount(0, description.length()) > MAX_DESCRIPTION_LENGTH) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'언제 적용할까요'는 " + MAX_DESCRIPTION_LENGTH + "자까지 입력할 수 있습니다.");
        }
        if (exceedsBytes(description, MAX_DESCRIPTION_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'언제 적용할까요'는 UTF-8 " + MAX_DESCRIPTION_BYTES + "바이트까지 입력할 수 있습니다.");
        }
    }

    private static void requireTitleFits(String title) {
        if (exceedsBytes(title, MAX_TITLE_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이름은 UTF-8 " + MAX_TITLE_BYTES
                    + "바이트(한글 약 " + MAX_TITLE_BYTES / 3 + "자)까지 입력할 수 있습니다.");
        }
    }

    private static boolean exceedsBytes(String text, int maxBytes) {
        return Utf8Text.prefixEndWithinBytes(text, maxBytes) < text.length();
    }

    /**
     * 사용자 삭제 시 그 사용자의 항목과 본문을 함께 제거한다.
     *
     * <p>참조무결성은 app 이 단독 소유한다 — 저장소 연쇄 삭제에 기대지 않는다. 본문을 먼저 지우는
     * 이유는 행이 먼저 사라지면 본문을 찾을 키를 잃기 때문이다.
     */
    @Override
    @Transactional
    public void purgeForUserDeletion(String userId) {
        textStoreService.deleteByEntity(TextStoreEntityType.CUSTOM_CONTEXT_COMMIT, userId);
        List<AgentCustomContext> items = agentCustomContextRepository
                .findByOwnerTypeAndOwnerKeyAndVersionIdIsNull(AgentCustomContextOwnerType.USER, userId);
        if (items.isEmpty()) {
            return;
        }
        items.forEach(r -> textStoreService.deleteByEntity(
                TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(r.getId())));
        agentCustomContextRepository.deleteAll(items);
        log.info("사용자 삭제에 따른 개인 컨텍스트 정리: userId={}, 건수={}", userId, items.size());
    }

    @Transactional(readOnly = true)
    public String readBody(Long id) {
        return textStoreService.read(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, String.valueOf(id), BODY_FIELD);
    }

    // user 소유 행은 quring 만 쓴다 — 이 서비스의 쓰기가 모두 여기를 지나므로 그 행은 없는 것과 같다(ACC-A9).
    private AgentCustomContext require(Long id) {
        return agentCustomContextRepository.findById(id)
                .filter(item -> item.getOwnerType() == AgentCustomContextOwnerType.UNIVERSE)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    private void validate(AgentCustomContextKind kind, String title, String description, String body) {
        if (title == null || title.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이름을 입력해주세요.");
        }
        requireTitleFits(title);
        validateBody(body);
        if (kind == AgentCustomContextKind.SKILL) {
            validateDescription(description);
        }
    }

    /**
     * 표시명을 프롬프트에 그대로 실을 수 있는 형태로 만든다. 한글·공백은 남긴다 — 이 값이 곧 발동
     * 판정의 라벨이라 의미가 살아 있어야 한다.
     *
     * <p>지우는 것은 판정 카탈로그의 구조를 깨는 문자뿐이다: 제어문자는 "한 줄 한 항목" 형식을,
     * 꺾쇠·중괄호는 그 카탈로그가 실리는 프롬프트의 태그·치환 토큰을 깨뜨린다.
     */
    public static String normalizeTitle(String title) {
        if (title == null) {
            return "";
        }
        return title.replaceAll("[\\p{Cntrl}\"'<>{}\\\\]", " ").replaceAll("\\s+", " ").trim();
    }

    /**
     * 소유자 안에서 title 은 유일하다. 발동 판정이 모델이 돌려준 title 로 항목을 되찾으므로, 겹치면
     * 하나만 고른 판정이 둘을 싣는다.
     *
     * @param excludeId 수정 시 자기 자신. 신규 등록이면 null
     */
    private void requireUniqueTitle(Long versionId, String title, Long excludeId) {
        if (titleTaken(versionId, title, excludeId)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "같은 이름이 이미 있습니다: " + title);
        }
    }

    /** 그 version 의 Universe 소유 Memory·Skill 이 이 이름을 이미 쓰는가 — 만들 때의 판정과 같다. */
    @Transactional(readOnly = true)
    public boolean universeTitleTaken(Long versionId, String title) {
        return titleTaken(versionId, normalizeTitle(title), null);
    }

    /** 만들 때 같은 이름으로 보는 둘은 같은 키를 갖는다. */
    public static String titleKey(String title) {
        return foldedTitle(normalizeTitle(title));
    }

    private boolean titleTaken(Long versionId, String title, Long excludeId) {
        List<AgentCustomContext> peers = agentCustomContextRepository.findByVersionIdAndOwnerTypeAndOwnerKey(versionId,
                AgentCustomContextOwnerType.UNIVERSE, AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY);
        // 판정이 이름을 찾는 방식(앞뒤 공백 제거·대소문자 무시, SkillCatalogs)으로 견준다 — DB 대조에 맡기면 collation 이
        // 배포마다 답을 바꾸고, 대소문자만 다른 둘이 서면 판정은 늘 첫 것만 찾아 둘째는 영영 불리지 않는다.
        String wanted = foldedTitle(title);
        return peers.stream()
                .filter(c -> excludeId == null || !excludeId.equals(c.getId()))
                .anyMatch(c -> wanted.equals(foldedTitle(c.getTitle())));
    }

    private static String foldedTitle(String title) {
        return title == null ? "" : title.trim().toLowerCase(Locale.ROOT);
    }
}
