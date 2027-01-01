package com.daquv.quvi.service.prompt;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.dto.context.Prompt;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * prompt 읽기 — 언제나 한 versionId 안에서 본다.
 *
 * <p>{@code scope} 인자의 null 은 "전역"이 아니라 <b>"현재 행위자의 active main"</b> 이며, 그 해석은
 * {@link ContextVersionResolver} 하나가 소유한다.
 *
 * <p>agentTypes 는 version 행이 아니라 그 version 의 Universe 에 사는 값이라 view 를 지을 때 입힌다 —
 * 같은 이름의 description 변형들은 같은 태그를 받는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PromptService {

    private final PromptMainRepository mainRepo;
    private final PromptContentHelper promptContentHelper;
    private final ContextVersionResolver versionResolver;
    private final ContextScopeService contextScopeService;

    public Optional<Prompt> getByName(String promptName, String description, Long scope) {
        if (promptName == null || promptName.isBlank()) return Optional.empty();
        if (description == null) return Optional.empty();

        Long versionId = versionResolver.resolve(scope);
        return mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                        versionId, promptName, description, PromptStatus.ACTIVE)
                .map(m -> toView(m, contextScopeService.scopeOf(
                        ContextScopeKind.PROMPT, versionId, promptName)));
    }

    public List<Prompt> findActiveByScope(Long scope) {
        Long versionId = versionResolver.resolve(scope);
        Map<String, Set<AgentType>> scopes = scopesOf(versionId);
        return mainRepo.findByVersionIdAndStatusOrderByPromptNameAsc(versionId, PromptStatus.ACTIVE)
                .stream()
                .map(m -> toView(m, ContextScopeService.scopeOf(scopes, m.getPromptName())))
                .toList();
    }

    /** 그 version 의 Universe 에 적힌 프롬프트 태그 전량 — 목록을 지을 때 한 번만 읽는다. */
    public Map<String, Set<AgentType>> scopesOf(Long versionId) {
        return contextScopeService.scopes(ContextScopeKind.PROMPT, versionId);
    }

    public List<String> listDescriptions(String promptName, Long scope) {
        if (promptName == null || promptName.isBlank()) return List.of();
        return mainRepo.findByVersionIdAndPromptNameAndStatus(
                        versionResolver.resolve(scope), promptName, PromptStatus.ACTIVE)
                .stream()
                .map(PromptMain::getDescription)
                .sorted()
                .toList();
    }

    /**
     * 여러 prompt 의 content 를 text_store 에서 한 번에 읽는다 — node 마다 {@link #resolveContent} 를
     * 부르면 prompt 하나당 조회가 1회씩 붙는다.
     *
     * @return promptId → content. 비어 있거나 없는 content 는 키 자체가 빠진다 — 호출자는 "본문 없음"을
     *         빈 문자열이 아니라 키 부재로 본다.
     */
    public Map<Long, String> readContents(Collection<Prompt> prompts) {
        if (prompts == null || prompts.isEmpty()) return Map.of();

        List<Long> ids = prompts.stream()
                .map(Prompt::getPromptId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) return Map.of();

        Map<Long, String> result = new HashMap<>(promptContentHelper.readBatch(ids));
        result.values().removeIf(c -> c == null || c.isEmpty());
        return result;
    }

    /**
     * node 배선을 거치지 않고 코드가 이름으로 부르는 prompt. 운영자가 같은 이름에 코드가 부르는 역할을 description
     * ({@code system}·{@code user}, 또는 {@code audit} 같은 변형의 역할)으로 만든 행이 있으면 그것을, 없으면
     * 제품 소유 행({@code seed - <role>})을 읽는다 —
     * 배선 화면이 없는 자리라 운영자 행을 고르는 길이 이 이름 하나다.
     */
    public Optional<String> resolveCodeWiredContent(String promptName, String role, Long scope) {
        Long versionId = versionResolver.resolve(scope);
        Optional<PromptMain> row = findActive(versionId, promptName, role);
        String description = role;
        if (row.isEmpty()) {
            description = SeedOwnership.role(role);
            row = findActive(versionId, promptName, description);
        }
        return readContent(row, promptName, description, scope);
    }

    public Optional<String> resolveContent(String promptName, String description, Long scope) {
        return readContent(findActive(versionResolver.resolve(scope), promptName, description),
                promptName, description, scope);
    }

    // 본문만 읽는 자리라 getByName 처럼 배선 태그(text_store)를 읽어 view 를 짓지 않는다.
    private Optional<PromptMain> findActive(Long versionId, String promptName, String description) {
        if (promptName == null || promptName.isBlank() || description == null) return Optional.empty();
        return mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                versionId, promptName, description, PromptStatus.ACTIVE);
    }

    private Optional<String> readContent(Optional<PromptMain> row, String promptName, String description, Long scope) {
        if (row.isEmpty()) {
            log.warn("Prompt not found: name={}, description={}, scope={}", promptName, description, scope);
            return Optional.empty();
        }
        String content = promptContentHelper.read(row.get().getId());
        if (content == null || content.isEmpty()) {
            log.warn("Prompt content empty: name={}, description={}, scope={}", promptName, description, scope);
            return Optional.empty();
        }
        return Optional.of(content);
    }

    static Prompt toView(PromptMain main, Set<AgentType> agentTypes) {
        return Prompt.builder()
                .promptId(main.getId())
                .promptName(main.getPromptName())
                .description(main.getDescription())
                .status(main.getStatus())
                .agentTypes(agentTypes)
                .createdAt(main.getCreatedAt())
                .updatedAt(main.getUpdatedAt())
                .versionId(main.getVersionId())
                .build();
    }
}
