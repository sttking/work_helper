package com.daquv.quvi.service.sl.io;

import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.Prompt;
import com.daquv.quvi.dto.context.ResponseFormat;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agent.WiringVersioning;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.util.JsonSchemaValidator;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.service.sl.SlPayloadFields.importedRows;
import static com.daquv.quvi.service.sl.SlPayloadFields.importedString;

/**
 * SL export/import 의 Global scope block — {@code prompts}·{@code tools}·{@code responseFormats}·{@code customContexts}·
 * {@code pipelineNodes}·{@code settings}. 좌표는 version 하나다.
 * {@code pipelineNodes} 는 Agent 로 개명한 뒤에도 그 이름이다 — 고객이 가진 export 파일이 그 키로 배선을 싣는다.
 *
 * <p><b>prompt/tool/responseFormat 은 payload 가 만들지 못한다</b> — 대상 version 에 매칭되는 행이 없으면 생성하지
 * 않고 warning 만 남긴다. {@code status} 도 본문처럼 대상 version(Branch) 의 행에 쓰고, main 에는 merge 로만 간다.
 */
@Service
@RequiredArgsConstructor
public class GlobalScopePortabilityService {

    private final PromptService promptService;
    private final PromptMainRepository promptMainRepository;
    private final PromptContentHelper promptContentHelper;
    private final ToolService toolService;
    private final ToolMainRepository toolMainRepository;
    private final ResponseFormatService responseFormatService;
    private final ResponseFormatMainRepository responseFormatMainRepository;
    private final CustomContextPortabilityService customContextPortability;
    private final ContextScopeService contextScopeService;
    private final WiringVersioning wiringVersioning;
    private final VersionSettingService versionSettingService;
    private final SeedOwnership seedOwnership;
    private final EntityManager entityManager;
    private final VersionWriteGuard versionWriteGuard;

    /** block 별 반영 건수. 경고는 호출자가 넘긴 목록에 쌓인다. */
    public record ImportResult(int promptsUpdated, int promptsSkipped, int toolsUpdated, int toolsSkipped,
                               int formatsUpdated, int formatsSkipped, int customContextsUpdated,
                               int customContextsAdded, int customContextsSkipped, int agentNodesUpdated,
                               int settingsUpdated) {

        public static final ImportResult NONE = new ImportResult(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    private static final class Tally {
        int promptsUpdated, promptsSkipped;
        int toolsUpdated, toolsSkipped;
        int formatsUpdated, formatsSkipped;
        int customContextsUpdated, customContextsAdded, customContextsSkipped;
        int agentNodesUpdated;
        int settingsUpdated;
        final List<String> warnings;

        Tally(List<String> warnings) {
            this.warnings = warnings;
        }

        ImportResult result() {
            return new ImportResult(promptsUpdated, promptsSkipped, toolsUpdated, toolsSkipped,
                    formatsUpdated, formatsSkipped, customContextsUpdated, customContextsAdded,
                    customContextsSkipped, agentNodesUpdated, settingsUpdated);
        }
    }

    /** 네 자원 모두 그 version 의 행을 그대로 내보낸다 — main/Branch 로 갈리던 조회 규칙이 사라졌다. */
    @Transactional(readOnly = true)
    public void export(Long versionId, Map<String, Object> result) {
        List<Prompt> prompts = promptService.findActiveByScope(versionId);
        List<Map<String, Object>> promptList = new ArrayList<>();
        for (Prompt prompt : prompts) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("promptName", prompt.getPromptName());
            p.put("description", prompt.getDescription());
            p.put("status", prompt.getStatus() != null ? prompt.getStatus().name() : null);
            p.put("pipelineTypes", agentTypeNames(prompt.getAgentTypes()));
            p.put("content", promptContentHelper.read(prompt.getPromptId()));
            promptList.add(p);
        }
        result.put("prompts", promptList);

        List<Tool> tools = toolService.findActiveByScope(versionId);
        List<Map<String, Object>> toolList = new ArrayList<>();
        for (Tool tool : tools) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("toolName", tool.getToolName());
            t.put("description", tool.getDescription());
            t.put("parameters", tool.getParameters());
            t.put("status", tool.getStatus() != null ? tool.getStatus().name() : null);
            toolList.add(t);
        }
        result.put("tools", toolList);

        List<ResponseFormat> formats = responseFormatService.findActiveByScope(versionId);
        List<Map<String, Object>> formatList = new ArrayList<>();
        for (ResponseFormat fmt : formats) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("formatName", fmt.getFormatName());
            f.put("description", fmt.getDescription());
            f.put("schema", fmt.getSchema());
            f.put("status", fmt.getStatus() != null ? fmt.getStatus().name() : null);
            f.put("pipelineTypes", agentTypeNames(fmt.getAgentTypes()));
            formatList.add(f);
        }
        result.put("responseFormats", formatList);

        // custom context도 프롬프트에 실리는 텍스트라 같은 블록에 싣는다. Semantic Context 는 SL 블록으로 나간다.
        result.put(CustomContextPortabilityService.CUSTOM_CONTEXTS_KEY, customContextPortability.export(versionId, false));
        // 배선은 위 행들을 이름으로 가리킨다 — 같은 version 의 것이 같이 나가야 들여온 곳에서 그대로 선다.
        result.put("pipelineNodes", wiringVersioning.exportNodes(versionId));
        // LLM·agent·채점 기본값도 그 version 의 값이다 — 같이 나가야 들여온 곳에서 같은 조건으로 돈다.
        result.put("settings", versionSettingService.export(versionId));
    }

    /**
     * @param versionId 쓸 수 있는 branch — 살아 있는 branch(ACTIVE) 가 아니면 거부된다.
     * @param warnings  항목별 경고가 이 목록 끝에 붙는다.
     */
    @Transactional
    public ImportResult importBlocks(Long versionId, Map<String, Object> payload, List<String> warnings) {
        versionWriteGuard.rejectIfNotWritable(versionId);
        Tally tally = new Tally(warnings);
        mergePrompts(versionId, payload, tally);
        mergeTools(versionId, payload, tally);
        mergeResponseFormats(versionId, payload, tally);
        mergeCustomContexts(versionId, payload, tally);
        mergeAgentNodes(versionId, payload, tally);
        mergeSettings(versionId, payload, tally);
        return tally.result();
    }

    private void mergePrompts(Long versionId, Map<String, Object> payload, Tally stats) {
        List<Map<String, Object>> importPrompts = importedRows(payload.get("prompts"), "prompts");
        if (importPrompts == null) {
            return;
        }
        for (Map<String, Object> ip : importPrompts) {
            String promptName = importedString(ip, "promptName", "prompts");
            if (promptName == null) continue;
            String promptEntry = "Prompt '" + promptName + "'";
            String description = importedString(ip, "description", promptEntry);

            // 매칭 identity = (promptName, description). 대상 version 안에서 찾는다 — version 을 빼면
            // 한 배포의 다른 Universe 가 쓰는 행을 덮는다.
            Optional<PromptMain> rowOpt = promptMainRepository
                    .findByVersionIdAndPromptNameAndDescriptionAndStatus(
                            versionId, promptName, description, PromptStatus.ACTIVE);
            if (rowOpt.isEmpty()) {
                stats.promptsSkipped++;
                String descHint = description != null ? " (description: '" + description + "')" : "";
                stats.warnings.add("Prompt '" + promptName + "'" + descHint + " 에 매칭되는 prompt가 없습니다");
                continue;
            }
            PromptMain row = rowOpt.get();

            Set<AgentType> ownedTypes = importedAgentTypes(ip);
            if (seedOwnership.ownsPrompt(row.getDescription())) {
                // 본문은 이 릴리스의 것이 맞다 — 옛 파일의 본문을 실으면 merge 가 main 을 옛 판으로 되돌린다.
                if (ownedTypes != null) importScope(ContextScopeKind.PROMPT, versionId, promptName, ownedTypes);
                stats.promptsSkipped++;
                stats.warnings.add("Prompt '" + promptName + "' (description: '" + description
                        + "') 는 제품 소유라 본문은 가져오지 않았습니다");
                continue;
            }

            PromptStatus newStatus = importedStatus(ip, promptEntry);
            if (newStatus != null) {
                if (newStatus != row.getStatus()) {
                    row.setStatus(newStatus);
                    promptMainRepository.save(row);
                }
            }

            if (ownedTypes != null) {
                importScope(ContextScopeKind.PROMPT, versionId, promptName, ownedTypes);
            }

            String importContent = importedString(ip, "content", promptEntry);
            if (importContent != null && !importContent.isEmpty()) {
                entityManager.flush();
                entityManager.clear();
                promptContentHelper.write(row.getId(), importContent);
            }
            stats.promptsUpdated++;
        }
    }

    /** 블록이 없는 옛 export 는 설정을 건드리지 않는다 — 있으면 그 version 의 설정을 통째로 바꾼다. */
    @SuppressWarnings("unchecked")
    private void mergeSettings(Long versionId, Map<String, Object> payload, Tally stats) {
        if (payload.get("settings") instanceof Map<?, ?> block) {
            stats.settingsUpdated += versionSettingService.importSettings(versionId,
                    (Map<String, Object>) block, stats.warnings);
        }
    }

    private void mergeAgentNodes(Long versionId, Map<String, Object> payload, Tally stats) {
        Object incoming = payload.get("pipelineNodes");
        if (!(incoming instanceof List<?> list)) {
            return;
        }
        stats.agentNodesUpdated += wiringVersioning.importNodes(versionId,
                importedRows(list, "pipelineNodes"), stats.warnings);
    }

    private void mergeCustomContexts(Long versionId, Map<String, Object> payload, Tally stats) {
        String key = CustomContextPortabilityService.CUSTOM_CONTEXTS_KEY;
        List<Map<String, Object>> incoming = importedRows(payload.get(key), key);
        if (incoming == null) {
            // v2.10.12 이전 export 의 키. 이 폴백이 빠지면 옛 파일이 커스텀 컨텍스트 0건으로, 경고 하나 없이
            // import 된다 — 가장 비싼 모양의 실패다.
            key = "rules";
            incoming = importedRows(payload.get(key), key);
        }
        // Semantic Context 가 SL 블록으로 옮기기 전의 파일은 그것도 여기 싣는다 — 세우는 규칙이 같아 그대로 들인다.
        CustomContextPortabilityService.Counts counts =
                customContextPortability.merge(versionId, incoming, key, false, stats.warnings);
        stats.customContextsUpdated += counts.updated();
        stats.customContextsAdded += counts.added();
        stats.customContextsSkipped += counts.skipped();
    }

    private void mergeTools(Long versionId, Map<String, Object> payload, Tally stats) {
        List<Map<String, Object>> importTools = importedRows(payload.get("tools"), "tools");
        if (importTools != null) {
            for (Map<String, Object> it : importTools) {
                String toolName = importedString(it, "toolName", "tools");
                if (toolName == null) continue;
                String toolEntry = "Tool '" + toolName + "'";

                // 매칭 identity = toolName
                Optional<ToolMain> mainOpt = toolMainRepository.findByVersionIdAndToolNameAndStatus(
                        versionId, toolName, PromptStatus.ACTIVE);
                if (mainOpt.isEmpty()) {
                    stats.toolsSkipped++;
                    stats.warnings.add("Tool '" + toolName + "' 에 매칭되는 tool이 없습니다");
                    continue;
                }
                ToolMain main = mainOpt.get();
                if (seedOwnership.ownsTool(main.getToolName())) {
                    stats.toolsSkipped++;
                    stats.warnings.add("Tool '" + toolName + "' 는 제품 소유라 가져오지 않았습니다");
                    continue;
                }

                String parameters = importedString(it, "parameters", toolEntry);
                String importDescription = importedString(it, "description", toolEntry);
                ToolManagementService.rejectIfTooLong(toolName, importDescription, parameters);
                JsonSchemaValidator.validate(parameters, "Tool[" + toolName + "].parameters");

                PromptStatus newStatus = importedStatus(it, toolEntry);
                if (newStatus != null) {
                    if (newStatus != main.getStatus()) {
                        main.setStatus(newStatus);
                    }
                }

                if (importDescription != null) main.setDescription(importDescription);
                if (parameters != null) main.setParameters(parameters);
                toolMainRepository.save(main);
                // 옛 export 파일의 도구 agentTypes 는 읽지 않는다 — 도구에는 그 축이 없다.
                stats.toolsUpdated++;
            }
        }
    }

    private void mergeResponseFormats(Long versionId, Map<String, Object> payload, Tally stats) {
        List<Map<String, Object>> importFormats = importedRows(payload.get("responseFormats"), "responseFormats");
        if (importFormats != null) {
            for (Map<String, Object> ifm : importFormats) {
                String formatName = importedString(ifm, "formatName", "responseFormats");
                if (formatName == null) continue;
                String formatEntry = "ResponseFormat '" + formatName + "'";

                // 매칭 identity = formatName
                Optional<ResponseFormatMain> mainOpt = responseFormatMainRepository
                        .findByVersionIdAndFormatNameAndStatus(versionId, formatName, PromptStatus.ACTIVE);
                if (mainOpt.isEmpty()) {
                    stats.formatsSkipped++;
                    stats.warnings.add("ResponseFormat '" + formatName + "' 에 매칭되는 response format이 없습니다");
                    continue;
                }
                ResponseFormatMain main = mainOpt.get();
                if (seedOwnership.ownsResponseFormat(main.getFormatName())) {
                    Set<AgentType> ownedTypes = importedAgentTypes(ifm);
                    if (ownedTypes != null) {
                        importScope(ContextScopeKind.RESPONSE_FORMAT, versionId, formatName, ownedTypes);
                    }
                    stats.formatsSkipped++;
                    stats.warnings.add("ResponseFormat '" + formatName + "' 는 제품 소유라 본문은 가져오지 않았습니다");
                    continue;
                }

                String schema = importedString(ifm, "schema", formatEntry);
                String importDescription = importedString(ifm, "description", formatEntry);
                ResponseFormatManagementService.rejectIfTooLong(formatName, importDescription, schema);
                JsonSchemaValidator.validate(schema, "ResponseFormat[" + formatName + "].schema");

                PromptStatus newStatus = importedStatus(ifm, formatEntry);
                if (newStatus != null) {
                    if (newStatus != main.getStatus()) {
                        main.setStatus(newStatus);
                    }
                }

                if (importDescription != null) main.setDescription(importDescription);
                if (schema != null) main.setSchema(schema);
                responseFormatMainRepository.save(main);
                Set<AgentType> formatTypes = importedAgentTypes(ifm);
                if (formatTypes != null) {
                    importScope(ContextScopeKind.RESPONSE_FORMAT, versionId, formatName, formatTypes);
                }
                stats.formatsUpdated++;
            }
        }
    }

    /** 파일이 든 태그로 그 version 의 배선을 덮는다 — 다른 version 에는 닿지 않는다. */
    private void importScope(ContextScopeKind kind, Long versionId, String name, Set<AgentType> types) {
        contextScopeService.set(kind, versionId, name, types);
    }

    private static PromptStatus importedStatus(Map<String, Object> row, String where) {
        String raw = importedString(row, "status", where);
        if (raw == null) return null;
        try {
            return PromptStatus.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 파일의 " + where + " 에서 status 값을 이 version 의 quvi 가 모릅니다: " + raw);
        }
    }

    private static List<String> agentTypeNames(Set<AgentType> types) {
        if (types == null) return List.of();
        return types.stream().map(Enum::name).sorted().toList();
    }

    /**
     * @return 키가 없으면 null — 이 필드를 모르던 옛 payload 가 대상의 분류를 universal 로 지우면 안 된다.
     *         빈 list 는 universal 로의 명시적 reset 이라 빈 set 으로 돌려준다.
     */
    private static Set<AgentType> importedAgentTypes(Map<String, Object> row) {
        Object raw = row.get("pipelineTypes");
        if (!(raw instanceof List<?> names)) return null;
        Set<AgentType> out = new LinkedHashSet<>();
        for (Object name : names) {
            if (!(name instanceof String s) || s.isBlank()) continue;
            Set<AgentType> read = AgentType.fromStored(s);
            if (read.isEmpty()) {
                // 모르는 태그를 빼고 들이면 그 항목이 다른 agent 에 실린다 — 배선을 바꿔 복원하느니 멈춘다.
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "이 파일이 든 pipelineTypes 값을 이 version 의 quvi 가 모릅니다: " + s.trim());
            }
            out.addAll(read);
        }
        return out;
    }
}
