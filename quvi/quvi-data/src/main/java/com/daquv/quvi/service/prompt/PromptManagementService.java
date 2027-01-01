package com.daquv.quvi.service.prompt;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.PromptSearchConditionDto;
import com.daquv.quvi.dto.context.PromptCreateRequestDto;
import com.daquv.quvi.dto.context.PromptResponseDto;
import com.daquv.quvi.dto.context.PromptUpdateRequestDto;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.dto.context.Prompt;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.agent.common.prompt.PromptType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agent.ContextUsageService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * prompt 쓰기 — 대상은 언제나 한 versionId 의 행이다.
 *
 * <p>편집 경로가 SL 핵심과 같아졌다: active main 은 직접 못 고치고 branch 를 파서 고친 뒤
 * merge 한다. 그 게이트는 {@link VersionWriteGuard#rejectIfNotWritable} 하나다.
 *
 * <p>agentTypes 도 같은 규약이다 — 행이 아니라 version 마다 이름이 키인 배선({@link ContextScopeService})
 * 이지만 fork 가 복사하고 diff 에 서고 merge 가 옮기므로, 고치는 자리는 branch 뿐이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class PromptManagementService {

    private static final Sort PROMPT_SORT = Sort.by("promptName").ascending()
            .and(Sort.by("description").ascending());

    private final PromptMainRepository mainRepo;
    private final PromptContentHelper promptContentHelper;
    private final ContextVersionResolver versionResolver;
    private final VersionWriteGuard versionWriteGuard;
    private final ContextScopeService contextScopeService;
    private final SeedOwnership seedOwnership;
    private final ContextUsageService contextUsageService;

    // ===== CRUD =====

    public PromptResponseDto createPrompt(PromptCreateRequestDto requestDto, Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(scope);

        String promptName = requestDto.getPromptName();
        if (!PromptType.isValidPrompt(promptName)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST,
                    "Invalid prompt name. Must be one of the valid prompts: "
                            + String.join(", ", PromptType.getAllPromptNames()));
        }
        String description = requestDto.getDescription() != null ? requestDto.getDescription() : "";
        rejectIfProductOwned(description);

        Optional<PromptMain> existing = mainRepo.findByVersionIdAndPromptNameAndDescription(
                scope, promptName, description);
        if (existing.isPresent()) {
            PromptMain main = existing.get();
            if (main.isActive()) {
                throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                        "이미 존재하는 프롬프트입니다: " + promptName);
            }
            // 지운(DEACTIVE) 같은 이름을 되살린다 — 유일성 제약이 (version, 이름, 설명) 이라 새로 못 만든다.
            main.reactivate();
            PromptMain saved = mainRepo.save(main);
            promptContentHelper.write(saved.getId(), requestDto.getContent());
            setScope(scope, promptName, requestDto.getAgentTypes());
            log.info("Prompt reactivated: promptId={}, versionId={}", saved.getId(), scope);
            return toResponse(view(saved, scope));
        }

        PromptMain saved = mainRepo.save(PromptMain.builder()
                .versionId(scope)
                .promptName(promptName)
                .description(description)
                .status(PromptStatus.ACTIVE)
                .build());
        promptContentHelper.write(saved.getId(), requestDto.getContent());
        setScope(scope, promptName, requestDto.getAgentTypes());

        log.info("Prompt created: promptId={}, versionId={}", saved.getId(), scope);
        return toResponse(view(saved, scope));
    }

    /**
     * <p>계약: {@code promptId} 는 {@code versionId} 소속이어야 한다 — 다른 version 의 행이면 없는 것으로
     * 취급한다. version 을 안 보고 id 로만 찾으면 branch 화면에서 다른 version 의 prompt 를 고치게 된다.
     */
    @Transactional(readOnly = true)
    public PromptResponseDto getPromptById(Long promptId, Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        return toResponse(view(require(promptId, scope), scope));
    }

    private Prompt view(PromptMain main, Long scope) {
        return PromptService.toView(main, contextScopeService.scopeOf(
                ContextScopeKind.PROMPT, scope, main.getPromptName()));
    }

    private void setScope(Long scope, String promptName, List<String> requested) {
        contextScopeService.set(ContextScopeKind.PROMPT, scope,
                promptName, ContextScopeService.parseAgentTypes(requested));
    }

    private PromptMain require(Long promptId, Long scope) {
        PromptMain main = mainRepo.findById(promptId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (!scope.equals(main.getVersionId()) || !main.isActive()) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        return main;
    }

    @Transactional(readOnly = true)
    public Page<PromptResponseDto> getPrompts(PromptSearchConditionDto condition,
                                                      Pageable pageable,
                                                      Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        Pageable sortedPageable = PageRequest.of(
                pageable.getPageNumber(), pageable.getPageSize(), PROMPT_SORT);

        Page<PromptMain> page = (condition != null && !condition.isEmpty())
                ? mainRepo.findByVersionIdAndPromptNameContainingIgnoreCaseAndStatus(
                        scope, condition.getPromptName().trim(), PromptStatus.ACTIVE, sortedPageable)
                : mainRepo.findByVersionIdAndStatus(scope, PromptStatus.ACTIVE, sortedPageable);

        Map<Long, String> contentMap = promptContentHelper.readBatch(
                page.getContent().stream().map(PromptMain::getId).toList());
        Map<String, Set<AgentType>> scopes = contextScopeService.scopes(
                ContextScopeKind.PROMPT, scope);
        return page.map(m -> toResponse(
                PromptService.toView(m, ContextScopeService.scopeOf(scopes, m.getPromptName())), contentMap));
    }

    public PromptResponseDto updatePrompt(Long promptId,
                                                  PromptUpdateRequestDto requestDto,
                                                  Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(scope);
        PromptMain main = require(promptId, scope);
        rejectIfProductOwned(main.getDescription());

        promptContentHelper.write(main.getId(), requestDto.getContent());
        if (requestDto.getAgentTypes() != null) {
            setScope(scope, main.getPromptName(), requestDto.getAgentTypes());
        }

        log.info("Prompt updated: promptId={}, versionId={}", main.getId(), scope);
        return toResponse(view(main, scope));
    }

    public void deletePrompt(Long promptId, Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(scope);
        PromptMain main = require(promptId, scope);
        rejectIfProductOwned(main.getDescription());
        // 같은 version 의 배선이 이 행을 가리키면 지우는 순간 그 node 는 prompt 없이 돈다 — 출구마다 따로 두면 한쪽만 바뀐다.
        List<NodeType> wired = contextUsageService.findPromptUsage(
                main.getPromptName(), main.getDescription(), scope);
        if (!wired.isEmpty()) {
            throw new PromptWiredException(wired);
        }

        promptContentHelper.delete(main.getId());
        main.deactivate();
        mainRepo.save(main);
        log.info("Prompt deleted: promptId={}, versionId={}", promptId, scope);
    }

    /** 행은 이름을 얻기 위해서만 찾는다 — 값은 version 의 배선 묶음에 산다. */
    @Transactional
    public void updateAgentTypesOnly(Long promptId, Set<AgentType> agentTypes, Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(scope);
        PromptMain main = require(promptId, scope);
        contextScopeService.set(ContextScopeKind.PROMPT, scope,
                main.getPromptName(), agentTypes);
    }

    // 고쳐도 다음 기동이 표준값으로 되돌린다 — 조용히 사라질 편집을 받지 않는다. 태그(agentTypes)는 행이 아니라
    // version 의 배선이라 이 판정 밖이다.
    private void rejectIfProductOwned(String description) {
        if (seedOwnership.ownsPrompt(description)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "description 이 '" + SeedOwnership.RESERVED_PREFIX + "' 로 시작하는 prompt 는 제품 소유라 매 기동"
                            + " 표준값으로 되돌아갑니다 — 만들거나 고치거나 지울 수 없습니다. 이 배포만 다르게 쓰려면"
                            + " 다른 description 으로 prompt 를 만들어 node 에 배선하거나 custom memory·skill 로 덧붙이세요.");
        }
    }

    // ===== Version lifecycle =====

    /**
     * 대상 version 의 행에 직접 쓴다. 되돌리기용 역스냅샷을 남기지 않는 이유는 남길 필요가 없어서다 —
     * 직전 값은 직전 main 커밋의 행에 그대로 살아 있다.
     */
    public void applyDiff(DiffEntry entry, Long targetVersionId) {
        String name = entry.getName();
        String description = entry.getDescription() != null ? entry.getDescription() : "";
        Optional<PromptMain> existing = mainRepo.findByVersionIdAndPromptNameAndDescription(
                targetVersionId, name, description);

        switch (entry.getStatus()) {
            case ADDED -> {
                if (existing.map(PromptMain::isActive).orElse(false)) break;
                PromptMain row = existing
                        .map(m -> { m.reactivate(); return m; })
                        .orElseGet(() -> PromptMain.builder()
                                .versionId(targetVersionId)
                                .promptName(name).description(description)
                                .status(PromptStatus.ACTIVE).build());
                PromptMain saved = mainRepo.save(row);
                String newContent = entry.newValueOf("content");
                if (newContent != null) promptContentHelper.write(saved.getId(), newContent);
            }
            case MODIFIED -> existing.filter(PromptMain::isActive).ifPresent(main -> {
                String newContent = entry.newValueOf("content");
                if (newContent != null) promptContentHelper.write(main.getId(), newContent);
            });
            case DELETED -> existing.ifPresent(main -> {
                promptContentHelper.delete(main.getId());
                mainRepo.delete(main);
            });
        }
    }

    /** version 복사 — 원본 version 의 ACTIVE 행을 대상 version 으로 그대로 옮겨 심는다. */
    public void forkToScope(Long srcScope, Long dstScope) {
        List<PromptMain> sources = mainRepo.findByVersionIdAndStatusOrderByPromptNameAsc(
                srcScope, PromptStatus.ACTIVE);
        if (sources.isEmpty()) return;

        Map<Long, String> contentMap = promptContentHelper.readBatch(
                sources.stream().map(PromptMain::getId).toList());

        List<PromptMain> copies = new ArrayList<>(sources.size());
        for (PromptMain s : sources) {
            copies.add(PromptMain.builder()
                    .versionId(dstScope)
                    .promptName(s.getPromptName())
                    .description(s.getDescription())
                    .status(s.getStatus())
                    .build());
        }
        List<PromptMain> saved = mainRepo.saveAll(copies);

        for (int i = 0; i < sources.size(); i++) {
            String content = contentMap.get(sources.get(i).getId());
            if (content != null && !content.isEmpty()) {
                promptContentHelper.write(saved.get(i).getId(), content);
            }
        }
    }

    public void deleteByScope(Long scope) {
        if (scope == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "deleteByScope requires a version scope.");
        }
        for (PromptMain row : mainRepo.findByVersionId(scope)) {
            promptContentHelper.delete(row.getId());
        }
        mainRepo.deleteByVersionId(scope);
    }

    // ===== Internal =====

    private PromptResponseDto toResponse(Prompt view) {
        return buildResponse(view, promptContentHelper.read(view.getPromptId()));
    }

    private PromptResponseDto toResponse(Prompt view, Map<Long, String> contentMap) {
        return buildResponse(view, contentMap.get(view.getPromptId()));
    }

    private PromptResponseDto buildResponse(Prompt prompt, String content) {
        PromptType type = PromptType.fromPromptName(prompt.getPromptName());
        String desc = prompt.getDescription();
        if ((desc == null || desc.isBlank()) && type != null) {
            desc = type.getDescription();
        }
        if (desc == null) desc = "";
        List<String> formatFields = type != null ? type.getFormatFields() : List.of();
        return new PromptResponseDto(
                prompt.getPromptId(), prompt.getPromptName(), content,
                formatFields, desc,
                prompt.getAgentTypes().stream().map(Enum::name).sorted().collect(Collectors.toList()),
                prompt.getCreatedAt(), prompt.getUpdatedAt());
    }
}
