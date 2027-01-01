package com.daquv.quvi.service.responseformat;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.ResponseFormatResponseDto;
import com.daquv.quvi.dto.context.ResponseFormatUpdateRequestDto;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.dto.context.ResponseFormat;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.JsonSchemaValidator;
import com.daquv.quvi.util.Utf8Text;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 쓰기 규약은 {@link PromptManagementService} 와 같다 — agentTypes 까지. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResponseFormatManagementService {

    private final ResponseFormatMainRepository mainRepo;
    private final ContextVersionResolver versionResolver;
    private final VersionWriteGuard versionWriteGuard;
    private final ContextScopeService contextScopeService;
    private final SeedOwnership seedOwnership;

    private static final Sort RF_SORT =
            Sort.by("formatName").ascending().and(Sort.by("description").ascending());

    @Transactional(readOnly = true)
    public List<ResponseFormatResponseDto> getAllActiveResponseFormats(Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        Map<String, Set<AgentType>> scopes = contextScopeService.scopes(
                ContextScopeKind.RESPONSE_FORMAT, scope);
        return mainRepo.findByVersionIdAndStatus(scope, PromptStatus.ACTIVE, RF_SORT)
                .stream()
                .map(m -> toResponse(ResponseFormatService.toView(
                        m, ContextScopeService.scopeOf(scopes, m.getFormatName()))))
                .toList();
    }

    @Transactional(readOnly = true)
    public ResponseFormatResponseDto getResponseFormatById(Long id, Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        return toResponse(view(require(id, scope, false), scope));
    }

    private ResponseFormat view(ResponseFormatMain main, Long scope) {
        return ResponseFormatService.toView(main, contextScopeService.scopeOf(
                ContextScopeKind.RESPONSE_FORMAT, scope, main.getFormatName()));
    }

    private void setScope(Long scope, String formatName, List<String> requested) {
        contextScopeService.set(ContextScopeKind.RESPONSE_FORMAT, scope,
                formatName, ContextScopeService.parseAgentTypes(requested));
    }

    /** @param activeOnly false 면 DEACTIVE 행도 돌려준다. */
    private ResponseFormatMain require(Long id, Long scope, boolean activeOnly) {
        ResponseFormatMain main = mainRepo.findById(id)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (!scope.equals(main.getVersionId()) || (activeOnly && !main.isActive())) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        return main;
    }

    /** 제품 소유 판정은 본문(description·schema)이 실려 올 때만 — 태그는 version 의 배선이라 seed 가 되돌리지 않는다. */
    @Transactional
    public ResponseFormatResponseDto updateResponseFormat(Long id, ResponseFormatUpdateRequestDto request,
                                                          Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(scope);
        boolean bodyEdit = request.getDescription() != null || request.getSchema() != null;
        ResponseFormatMain main = require(id, scope, true);
        if (bodyEdit) rejectIfProductOwned(main.getFormatName());
        rejectIfTooLong(main.getFormatName(), request.getDescription(), request.getSchema());
        JsonSchemaValidator.validate(request.getSchema(), "ResponseFormat[" + main.getFormatName() + "].schema");

        if (request.getDescription() != null) main.setDescription(request.getDescription());
        if (request.getSchema() != null) main.setSchema(request.getSchema());
        if (bodyEdit) mainRepo.save(main);
        if (request.getAgentTypes() != null) {
            setScope(scope, main.getFormatName(), request.getAgentTypes());
        }

        log.info("ResponseFormat updated: id={}, versionId={}", main.getId(), scope);
        return toResponse(view(main, scope));
    }

    // parser 코드와 같은 릴리스에 묶인 정의라 다음 기동이 표준값으로 되돌린다. 태그는 Universe 의 값이라 막지 않는다.
    private void rejectIfProductOwned(String formatName) {
        if (seedOwnership.ownsResponseFormat(formatName)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + formatName + "' 는 제품 소유 응답 형식이라 매 기동 표준값으로 되돌아갑니다 — 만들거나 고치거나"
                            + " 지울 수 없습니다.");
        }
    }

    // 칼럼 폭을 넘기면 DBMS 에 따라 오류이거나 조용히 잘려, 운영자는 이유 없는 500 을 받는다.
    public static void rejectIfTooLong(String formatName, String description, String schema) {
        rejectFieldIfTooLong(formatName, "description", description);
        rejectFieldIfTooLong(formatName, "schema", schema);
    }

    private static void rejectFieldIfTooLong(String formatName, String field, String value) {
        // 칼럼 폭은 Oracle 계열에서 바이트라 문자 수로 재면 한글 본문이 검사를 지나 DB 에서 터진다.
        if (Utf8Text.exceedsBytes(value, ResponseFormatMain.TEXT_MAX_LENGTH)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "응답 형식 '" + formatName + "' 의 " + field + " 가 너무 깁니다 (UTF-8 "
                            + value.getBytes(StandardCharsets.UTF_8).length + "바이트) — UTF-8 "
                            + ResponseFormatMain.TEXT_MAX_LENGTH + "바이트(한글 약 "
                            + ResponseFormatMain.TEXT_MAX_LENGTH / 3 + "자) 이하여야 합니다.");
        }
    }

    /** 행은 이름을 얻기 위해서만 찾는다 — 값은 version 의 배선 묶음에 산다. */
    @Transactional
    public void updateAgentTypesOnly(Long id, Set<AgentType> agentTypes, Long versionId) {
        Long scope = versionResolver.resolve(versionId);
        versionWriteGuard.rejectIfNotWritable(scope);
        ResponseFormatMain main = require(id, scope, false);
        contextScopeService.set(ContextScopeKind.RESPONSE_FORMAT, scope,
                main.getFormatName(), agentTypes);
    }

    // ===== Version lifecycle =====

    @Transactional
    public void applyDiff(DiffEntry entry, Long targetVersionId) {
        String name = entry.getName();
        Optional<ResponseFormatMain> existing =
                mainRepo.findByVersionIdAndFormatName(targetVersionId, name);
        switch (entry.getStatus()) {
            case ADDED -> {
                if (existing.map(ResponseFormatMain::isActive).orElse(false)) break;
                ResponseFormatMain rf = existing
                        .map(r -> { r.reactivate(); return r; })
                        .orElseGet(() -> ResponseFormatMain.builder()
                                .versionId(targetVersionId).formatName(name).build());
                applyScalarFields(rf, entry);
                rejectIfTooLong(name, rf.getDescription(), rf.getSchema());
                JsonSchemaValidator.validate(rf.getSchema(), "ResponseFormat[" + name + "].schema");
                mainRepo.save(rf);
            }
            case MODIFIED -> existing.filter(ResponseFormatMain::isActive).ifPresent(main -> {
                applyScalarFields(main, entry);
                rejectIfTooLong(name, main.getDescription(), main.getSchema());
                JsonSchemaValidator.validate(main.getSchema(), "ResponseFormat[" + name + "].schema");
                mainRepo.save(main);
            });
            case DELETED -> existing.ifPresent(mainRepo::delete);
        }
    }

    @Transactional
    public void forkToScope(Long srcScope, Long dstScope) {
        List<ResponseFormatMain> sources = mainRepo.findByVersionIdAndStatusOrderByFormatNameAsc(
                srcScope, PromptStatus.ACTIVE);
        List<ResponseFormatMain> copies = new ArrayList<>(sources.size());
        for (ResponseFormatMain s : sources) {
            copies.add(ResponseFormatMain.builder()
                    .versionId(dstScope)
                    .formatName(s.getFormatName())
                    .description(s.getDescription())
                    .schema(s.getSchema())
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
    private void applyScalarFields(ResponseFormatMain rf, DiffEntry entry) {
        if (entry.changesField("description")) rf.setDescription(entry.newValueOf("description"));
        if (entry.changesField("schema")) rf.setSchema(entry.newValueOf("schema"));
    }

    private ResponseFormatResponseDto toResponse(ResponseFormat view) {
        return ResponseFormatResponseDto.builder()
                .id(view.getId())
                .formatName(view.getFormatName())
                .description(view.getDescription())
                .schema(view.getSchema())
                .status(view.getStatus().name())
                .agentTypes(view.getAgentTypes().stream().map(Enum::name).sorted().toList())
                .createdAt(view.getCreatedAt())
                .updatedAt(view.getUpdatedAt())
                .build();
    }
}
