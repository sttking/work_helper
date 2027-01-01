package com.daquv.quvi.service.tool;

import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 읽기 규약은 {@link com.daquv.quvi.service.prompt.PromptService} 와 같다 — 언제나 한 versionId 안. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolService {

    private final ToolMainRepository mainRepo;
    private final ContextVersionResolver versionResolver;

    public Optional<Tool> getByName(String toolName, Long scope) {
        if (toolName == null || toolName.isBlank()) return Optional.empty();
        Long versionId = versionResolver.resolve(scope);
        return mainRepo.findByVersionIdAndToolNameAndStatus(versionId, toolName, PromptStatus.ACTIVE)
                .map(ToolService::toView);
    }

    public List<Tool> findActiveByScope(Long scope) {
        Long versionId = versionResolver.resolve(scope);
        return mainRepo.findByVersionIdAndStatusOrderByToolNameAsc(versionId, PromptStatus.ACTIVE)
                .stream()
                .map(ToolService::toView)
                .toList();
    }

    public List<String> activeToolNames(Long scope) {
        return mainRepo.findByVersionIdAndStatusOrderByToolNameAsc(
                        versionResolver.resolve(scope), PromptStatus.ACTIVE)
                .stream().map(ToolMain::getToolName).toList();
    }

    /**
     * 행의 parameters 를 agent 에게 나갈 스키마로. 비었거나 JSON 이 아니면 null — 스키마 없이 나간다(못 읽는
     * 행을 다른 값으로 메우면 망가진 행이 정상처럼 보인다).
     */
    public static Map<String, Object> parameterSchema(String toolName, String parametersJson) {
        if (parametersJson == null || parametersJson.isBlank()) return null;
        try {
            return JsonMappers.DEFAULT.readValue(parametersJson, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.warn("도구 '{}' 의 parameters 가 JSON 이 아니라 스키마 없이 나간다: {}", toolName, e.getMessage());
            return null;
        }
    }

    static Tool toView(ToolMain main) {
        return Tool.builder()
                .id(main.getId())
                .toolName(main.getToolName())
                .description(main.getDescription())
                .parameters(main.getParameters())
                .status(main.getStatus())
                .createdAt(main.getCreatedAt())
                .updatedAt(main.getUpdatedAt())
                .versionId(main.getVersionId())
                .build();
    }
}
