package com.daquv.quvi.service.tool;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.ToolResponseDto;
import com.daquv.quvi.dto.context.ToolUpdateRequestDto;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.JsonSchemaValidator;
import com.daquv.quvi.util.Utf8Text;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 쓰기 규약은 {@link com.daquv.quvi.service.prompt.PromptManagementService} 와 같다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ToolManagementService {

    private final ToolMainRepository mainRepo;
    private final NodeConfigRepository nodeConfigRepo;
    private final ApplicationEventPublisher eventPublisher;
    private final ContextVersionResolver versionResolver;
    private final VersionWriteGuard versionWriteGuard;
    private final NativeToolCoverage coverage;
    private final SeedOwnership seedOwnership;

    private static final Sort TOOL_SORT =
            Sort.by("toolName").ascending().and(Sort.by("description").ascending());

    @Transactional(readOnly = true)
    public List<ToolResponseDto> getAllActiveTools(Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        return mainRepo.findByVersionIdAndStatus(scope, PromptStatus.ACTIVE, TOOL_SORT)
                .stream()
                .map(m -> toResponse(ToolService.toView(m)))
                .toList();
    }

    @Transactional(readOnly = true)
    public ToolResponseDto getToolById(Long id, Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        return toResponse(ToolService.toView(require(id, scope, false)));
    }

    /** @param activeOnly false 면 DEACTIVE 행도 돌려준다 — 되살리기 경로가 그것을 찾아야 한다. */
    private ToolMain require(Long id, Long scope, boolean activeOnly) {
        ToolMain main = mainRepo.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (!scope.equals(main.getVersionId()) || (activeOnly && !main.isActive())) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        return main;
    }

    @Transactional
    public ToolResponseDto updateTool(Long id, ToolUpdateRequestDto request, Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(scope);
        ToolMain main = require(id, scope, true);
        rejectIfProductOwned(main.getToolName());
        rejectIfTooLong(main.getToolName(), request.getDescription(), request.getParameters());
        JsonSchemaValidator.validate(request.getParameters(), "Tool[" + main.getToolName() + "].parameters");

        if (request.getDescription() != null) main.setDescription(request.getDescription());
        if (request.getParameters() != null) main.setParameters(request.getParameters());
        mainRepo.save(main);

        log.info("Tool updated: toolId={}, versionId={}", main.getId(), scope);
        return toResponse(ToolService.toView(main));
    }

    @Transactional
    public void deleteTool(Long id, Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(scope);
        ToolMain main = require(id, scope, true);
        rejectIfProductOwned(main.getToolName());

        main.deactivate();
        mainRepo.save(main);
        int unlinked = unlinkFromNodeConfigs(main.getToolName(), scope);
        // 참조를 실제로 뗐는지와 무관하게 evict — 도구 정의가 캐시된 AgentStepConfig 안에 값으로
        // 박혀 있어 은퇴만으로도 이미 stale 이다.
        eventPublisher.publishEvent(new SemanticCacheEvents.AgentConfigChanged(
                "tool retired (name=" + main.getToolName() + ")"));
        log.info("Tool deactivated: toolId={}, nodeConfigsUnlinked={}", id, unlinked);
    }

    // 핸들러 코드와 같은 릴리스에 묶인 정의라 다음 기동이 표준값으로 되돌린다. 은퇴한 이름은 manifest 에
    // 없으므로 여기 안 걸리고 지울 수 있다.
    private void rejectIfProductOwned(String toolName) {
        if (seedOwnership.ownsTool(toolName)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + toolName + "' 는 제품 소유 도구라 매 기동 표준값으로 되돌아갑니다 — 만들거나 고치거나 지울 수"
                            + " 없습니다. 이 배포만의 사용 지침은 custom memory·skill 로 덧붙이세요.");
        }
    }

    // 칼럼 폭을 넘기면 DBMS 에 따라 오류이거나 조용히 잘려, 운영자는 이유 없는 500 을 받는다.
    public static void rejectIfTooLong(String toolName, String description, String parameters) {
        rejectFieldIfTooLong(toolName, "description", description);
        rejectFieldIfTooLong(toolName, "parameters", parameters);
    }

    private static void rejectFieldIfTooLong(String toolName, String field, String value) {
        // 칼럼 폭은 Oracle 계열에서 바이트라 문자 수로 재면 한글 본문이 검사를 지나 DB 에서 터진다.
        if (Utf8Text.exceedsBytes(value, ToolMain.TEXT_MAX_LENGTH)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "도구 '" + toolName + "' 의 " + field + " 가 너무 깁니다 (UTF-8 "
                            + value.getBytes(StandardCharsets.UTF_8).length + "바이트) — UTF-8 "
                            + ToolMain.TEXT_MAX_LENGTH + "바이트(한글 약 " + ToolMain.TEXT_MAX_LENGTH / 3
                            + "자) 이하여야 합니다.");
        }
    }

    /**
     * 은퇴한 도구 이름을 그 version 의 node 설정에서 뗀다 — 배선도 version 의 값이라 같은 branch 에서 함께 고쳐져
     * 한 PR 로 오른다. {@code tool_names} 는 참조 테이블이 아니라
     * JSON 배열 문자열이라 DB 가 참조를 지켜주지 못하므로 app 이 직접 지운다.
     *
     * <p>MCP 도구 이름은 여기 들어올 수 없다 — {@code quvi_tool_main} 행이 없어 애초에 은퇴 대상이
     * 아니다. "원격 서버가 잠깐 죽어 해석 실패" 를 은퇴로 오인해 지우는 사고가 구조적으로 막힌다.
     *
     * <p>이름 포함 여부를 SQL 로 좁히지 않고 전건을 훑는다 — 배열이 문자열이라 LIKE 패턴이 JSON
     * 이스케이프에 의존하게 되고, 운영자의 드문 삭제 조작 한 번에 node 설정 테이블(설정당 node 수)을
     * 읽는 비용은 그 위험을 살 만큼 크지 않다.
     */
    private int unlinkFromNodeConfigs(String toolName, Long versionId) {
        int unlinked = 0;
        for (NodeConfig nc : nodeConfigRepo.findByVersionId(versionId)) {
            List<String> names = nc.getToolNameList();
            if (!names.contains(toolName)) continue;
            nc.setToolNameList(names.stream().filter(n -> !n.equals(toolName)).toList());
            nodeConfigRepo.save(nc);
            unlinked++;
        }
        return unlinked;
    }

    // ===== Version lifecycle =====

    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId) {
        String name = entry.getName();
        Optional<ToolMain> existing = mainRepo.findByVersionIdAndToolName(targetVersionId, name);
        switch (entry.getStatus()) {
            case ADDED -> {
                if (existing.map(ToolMain::isActive).orElse(false)) break;
                ToolMain tool = existing
                        .map(t -> { t.reactivate(); return t; })
                        .orElseGet(() -> ToolMain.builder()
                                .versionId(targetVersionId).toolName(name).build());
                applyScalarFields(tool, entry);
                rejectIfTooLong(name, tool.getDescription(), tool.getParameters());
                JsonSchemaValidator.validate(tool.getParameters(), "Tool[" + name + "].parameters");
                mainRepo.save(tool);
            }
            case MODIFIED -> existing.filter(ToolMain::isActive).ifPresent(main -> {
                applyScalarFields(main, entry);
                rejectIfTooLong(name, main.getDescription(), main.getParameters());
                JsonSchemaValidator.validate(main.getParameters(), "Tool[" + name + "].parameters");
                mainRepo.save(main);
            });
            case DELETED -> existing.ifPresent(mainRepo::delete);
        }
    }

    @Transactional
    public void forkToScope(Long srcScope, Long dstScope) {
        List<ToolMain> sources = mainRepo.findByVersionIdAndStatusOrderByToolNameAsc(
                srcScope, PromptStatus.ACTIVE);
        List<ToolMain> copies = new ArrayList<>(sources.size());
        for (ToolMain s : sources) {
            copies.add(ToolMain.builder()
                    .versionId(dstScope)
                    .toolName(s.getToolName())
                    .description(s.getDescription())
                    .parameters(s.getParameters())
                    .status(s.getStatus())
                    .build());
        }
        mainRepo.saveAll(copies);
    }

    @Transactional
    public void deleteByScope(Long scope) {
        if (scope == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "deleteByScope requires a version scope.");
        }
        mainRepo.deleteByVersionId(scope);
    }

    // ===== Internal =====

    // 새 값 null 은 "그대로" 가 아니라 비운 변경이다 — 건너뛰면 base 가 빈 필드를 discard 해도 Branch 값이 남는다.
    private void applyScalarFields(ToolMain tool, DiffEntry entry) {
        if (entry.changesField("description")) tool.setDescription(entry.newValueOf("description"));
        if (entry.changesField("parameters")) tool.setParameters(entry.newValueOf("parameters"));
    }

    private ToolResponseDto toResponse(Tool view) {
        return ToolResponseDto.builder()
                .id(view.getId())
                .toolName(view.getToolName())
                .description(view.getDescription())
                .parameters(view.getParameters())
                .status(view.getStatus().name())
                .handlerMissing(coverage.isUnhandled(view.getToolName()))
                .createdAt(view.getCreatedAt())
                .updatedAt(view.getUpdatedAt())
                .build();
    }
}
