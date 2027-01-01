package com.daquv.quvi.service.responseformat;

import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.dto.context.ResponseFormat;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 읽기 규약은 {@link PromptService} 와 같다 — 언제나 한 versionId 안.
 * agentTypes 만 예외다: version 행이 아니라 그 version 의 Universe 에 사는 값을 view 에 입힌다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResponseFormatService {

    private final ResponseFormatMainRepository mainRepo;
    private final ContextVersionResolver versionResolver;
    private final ContextScopeService contextScopeService;

    public Optional<ResponseFormat> getByName(String formatName, Long scope) {
        if (formatName == null || formatName.isBlank()) return Optional.empty();
        Long versionId = versionResolver.resolve(scope);
        return mainRepo.findByVersionIdAndFormatNameAndStatus(versionId, formatName, PromptStatus.ACTIVE)
                .map(m -> toView(m, contextScopeService.scopeOf(
                        ContextScopeKind.RESPONSE_FORMAT, versionId, formatName)));
    }

    public List<ResponseFormat> findActiveByScope(Long scope) {
        Long versionId = versionResolver.resolve(scope);
        Map<String, Set<AgentType>> scopes = scopesOf(versionId);
        return mainRepo.findByVersionIdAndStatusOrderByFormatNameAsc(versionId, PromptStatus.ACTIVE)
                .stream()
                .map(m -> toView(m, ContextScopeService.scopeOf(scopes, m.getFormatName())))
                .toList();
    }

    /** 그 version 의 Universe 에 적힌 응답 형식 태그 전량 — 목록을 지을 때 한 번만 읽는다. */
    public Map<String, Set<AgentType>> scopesOf(Long versionId) {
        return contextScopeService.scopes(
                ContextScopeKind.RESPONSE_FORMAT, versionId);
    }

    static ResponseFormat toView(ResponseFormatMain main, Set<AgentType> agentTypes) {
        return ResponseFormat.builder()
                .id(main.getId())
                .formatName(main.getFormatName())
                .description(main.getDescription())
                .schema(main.getSchema())
                .status(main.getStatus())
                .agentTypes(agentTypes)
                .createdAt(main.getCreatedAt())
                .updatedAt(main.getUpdatedAt())
                .versionId(main.getVersionId())
                .build();
    }
}
