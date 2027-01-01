package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.tool.BranchWriteTools;
import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.ToolAccess;
import com.daquv.quvi.agent.tool.settings.IssuedSecret;
import com.daquv.quvi.agent.tool.settings.SettingArea;
import com.daquv.quvi.agent.tool.settings.SettingBundle;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.tool.ConfirmCardApplied;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.dto.tool.ToolCall;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.dbbrowse.AgentWriteService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sql.write.WriteTrail;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 확인 카드의 [적용] — 함께 지워지거나 다시 쓰이는 것을 본 사람이 누른 그 호출을 그 사람으로 실행한다. 확인을 요구하는
 * 도구가 confirm 을 실행으로 읽는 것은 이 길(과 Suggestion 의 [반영])뿐이라, agent 는 확인 없이 적용하지 못한다.
 */
@Service
@RequiredArgsConstructor
public class ConfirmCardApplyService {

    // 화면이 확인 모달을 띄우는 자리 — 그 밖의 도구는 카드로 부를 까닭이 없다.
    static final Set<ToolName> CONFIRMED_TOOLS = Collections.unmodifiableSet(EnumSet.of(ToolName.EDIT_TABLE, ToolName.EDIT_COLUMN,
            ToolName.SET_COLUMN_VISIBILITY, ToolName.DELETE_EXPRESSION, ToolName.EDIT_COLUMN_LABEL,
            ToolName.DELETE_TABLE, ToolName.DELETE_COLUMN, ToolName.DELETE_JOIN,
            ToolName.SUBMIT_ANALYSIS_REVIEW,
            // Decision Training 에서 사람만 정하는 것(DN-I3·DN-I10) — 화면은 버튼 하나지만 agent 는 제안까지만 한다.
            // 그 밖의 op 는 카드 없이 쓰므로 핸들러가 누름을 거절한다.
            ToolName.EDIT_TRAINING,
            // Universe 자체의 연산(EditUniverses 의 op 모두) — 누가 어느 데이터에 서는지와 되돌릴 수 없는 해체는 사람이 정한다.
            ToolName.EDIT_UNIVERSES,
            // 설정 화면의 저장과 그 화면의 버튼 — Version 의 설정은 대화의 Branch 에, Universe 와 배포의 값은 그 자리에 쓴다.
            // Detection 의 처리, Query Guard 의 Safe Pool·실측도 그 영역의 버튼이라 여기로 온다.
            ToolName.EDIT_RESOURCES, ToolName.EDIT_QU_FEED, ToolName.EDIT_PIPELINES, ToolName.EDIT_PROSPECTOR,
            ToolName.EDIT_STARTER_QUESTIONS,
            // Agent 화면의 영역(area) — 영역이 아닌 memory·skill·prompt 는 카드 없이 Branch 에 쓰므로 핸들러가 누름을 거절한다.
            ToolName.EDIT_CONTEXT,
            // Issue 의 말 가운데 되돌릴 수 없거나 남의 눈에 닿는 것 — 답한 사람으로 agent 가 따로 도는 답, 신고자에게 가는 답,
            // 그 사람 이름으로 남은 댓글을 고치거나 지우는 것(EditIssues 의 op — 초안·수정 카드는 Issue 화면의 길이라 핸들러가
            // 여기서 거절한다).
            ToolName.EDIT_ISSUES,
            // 사람이 책임지는 Document Query 쓰기(EditDocument 의 op)와, 고객 DB 에 나가는 refresh·Column Profile 수집(EditDecodingRules
            // 의 op — 그 밖의 op 는 카드 없이 Branch 에 쓰므로 핸들러가 누름을 거절한다).
            ToolName.EDIT_DOCUMENT, ToolName.EDIT_DECODING_RULES,
            // Physical Table 을 들이는 것 — DB 나 DDL 을 읽어 Semantic Table 여럿을 한꺼번에 쓴다.
            ToolName.IMPORT_TABLES,
            // Eval Run 지우기(EditEval 의 op delete) — 되돌릴 수 없다 — 와 Eval Case 파일 반입(op import). 돌리기·중지는 카드 없이
            // 하므로 핸들러가 누름을 거절한다.
            ToolName.EDIT_EVAL,
            // 읽기 전용이 아닌 문장 — 읽기는 카드 없이 돌고, 쓰기만 승인한 사람으로 돈다(핸들러가 다시 판정한다).
            ToolName.EXECUTE_SQL,
            // Code Mapping 의 지금 수집과 JSON 가져오기 — 수집은 고객 DB 에 문장을 돌리고, 가져오기는 파일 한 벌로 Branch 의 값을 한꺼번에 바꾼다.
            ToolName.EDIT_CODE_MAPPINGS));

    // Column Label 저장소 쓰기와 분석 답변 리뷰는 Version 밖이라 main 위에서도 돈다 — 그 version 은 대화가 선 자리일 뿐이다.
    // 설정 카드는 Version 의 설정을 실었을 때만 Branch 에 쓰고, 그 쓰기는 저장이 VersionWriteGuard 로 잰다.
    private static final Set<ToolName> OUTSIDE_VERSION = EnumSet.of(ToolName.EDIT_COLUMN_LABEL,
            ToolName.SUBMIT_ANALYSIS_REVIEW,
            ToolName.EDIT_UNIVERSES,
            ToolName.EDIT_RESOURCES, ToolName.EDIT_QU_FEED, ToolName.EDIT_PIPELINES, ToolName.EDIT_PROSPECTOR,
            ToolName.EDIT_STARTER_QUESTIONS, ToolName.EDIT_CONTEXT,
            ToolName.EDIT_ISSUES,
            // 관측이라 Version 의 행이 아니다 — refresh 는 active main 의 문장으로, 수집은 어느 Version 에서든 돈다. Document Query 의
            // 등록·수정·거두기 카드는 Branch 에 쓰고, 그 쓰기는 저장이 VersionWriteGuard 로 잰다(설정 카드와 같다).
            ToolName.EDIT_DOCUMENT, ToolName.EDIT_DECODING_RULES,
            // Eval Run 은 Universe 의 행이다. Eval Case 파일 반입은 Branch 에 쓰고 그 쓰기는 설정 카드처럼 등록이 VersionWriteGuard 로 잰다.
            ToolName.EDIT_EVAL,
            // 고객 DB 에 쓴다 — Version 의 행이 아니라 Branch 도, main 위의 거절도 없다.
            ToolName.EXECUTE_SQL,
            // 지금 수집은 main 이 읽는 수집 값을 바꾸는 것이라 Version 의 행이 아니라 main 위에서도 돈다. JSON 가져오기는 Branch 에 쓰고 그 쓰기는
            // 설정 카드처럼 저장(CodeMappingPortabilityService)이 VersionWriteGuard 로 잰다.
            ToolName.EDIT_CODE_MAPPINGS);

    private final SlVersionQueryService versionQueryService;
    private final VersionWriteGuard versionWriteGuard;
    private final QuviRuntimeConfigurationProvider configProvider;
    private final ObjectProvider<ComponentFactory> componentFactory;
    private final UserRoleService userRoleService;
    private final SettingService settingService;
    private final UniverseScopeGuard scopeGuard;
    private final AuditLogService auditLogService;
    // 부를 때 푼다 — 쓰기 서비스는 실행 스택을 끌어와 이 서비스와 의존이 한 바퀴를 돈다. null 이면 거절을 남길 자리가 없다.
    private ObjectProvider<AgentWriteService> agentWriteService;

    @Autowired
    void setAgentWriteService(ObjectProvider<AgentWriteService> agentWriteService) {
        this.agentWriteService = agentWriteService;
    }

    // 거절의 줄이 그 쓰기를 물을 때와 같은 DB Source 를 적게 — 카드는 호출 인자만 실어 DB Source 는 다시 정한다.
    private ObjectProvider<DbSourceService> dbSourceService;

    @Autowired
    void setDbSourceService(ObjectProvider<DbSourceService> dbSourceService) {
        this.dbSourceService = dbSourceService;
    }

    // 옛 EditSettings 카드를 지금 그 영역을 맡은 쌍으로 보낼 때만 읽는다 — 없으면 옛 카드는 EditResources 로 간다.
    private ObjectProvider<SettingArea> settingAreas;

    @Autowired
    void setSettingAreas(ObjectProvider<SettingArea> settingAreas) {
        this.settingAreas = settingAreas;
    }

    /**
     * 이 카드의 [적용]이 대화의 Branch 에 쓰는가 — Version 밖의 것(Column Label 저장소 등)은 main 위에서도 돈다. Decision Head 를
     * 두고 지우는 EditTraining 의 op 처럼 op 로 Version 밖으로 가는 것도 있다({@link BranchWriteTools#opOutsideBranch}).
     */
    public static boolean writesVersion(String tool, Map<String, Object> arguments) {
        return ToolName.of(tool).map(t -> !OUTSIDE_VERSION.contains(t)).orElse(true)
                && !BranchWriteTools.opOutsideBranch(tool, arguments);
    }

    /**
     * 원문을 보일 카드가 없는 누름(MCP 의 사람 결정) — 그 결과는 client 의 agent 가 읽으므로 비밀을 발급하는 저장은 거절된다. 그
     * 답은 form elicitation 으로 왔으므로 쓰기 줄은 그 길을 적는다.
     *
     * @return 편집 도구의 응답 data. 누르는 사이 함께 바뀌는 것이 달라졌어도 누른 사람의 확인으로 실행한다
     */
    public Object apply(Long versionId, String tool, Map<String, Object> arguments, String actorUserId) {
        return run(versionId, tool, arguments, Map.of(), actorUserId, null, WriteTrail.VIA_FORM);
    }

    /**
     * 콘솔 카드의 [적용].
     *
     * @param secrets 카드의 입력창에서 사람이 넣은 비밀 칸 이름 → 값. 인자와 따로 받아 tool 인자·Audit Log·응답 어디에도 싣지 않는다
     * @return 편집 도구의 응답 data 와, 저장이 발급한 비밀 — 비밀은 이 응답으로 누른 사람의 카드에만 간다
     */
    public ConfirmCardApplied apply(Long versionId, String tool, Map<String, Object> arguments,
                                    Map<String, String> secrets, String actorUserId) {
        List<IssuedSecret> issued = new ArrayList<>();
        Object result = run(versionId, tool, arguments, secrets, actorUserId, issued, null);
        return new ConfirmCardApplied(result, issued);
    }

    /**
     * 카드의 [취소] — 아무것도 쓰지 않는다. 읽기 전용이 아닌 문장의 카드만 그 거절을 사람이 적은 까닭과 함께 남긴다. 그 밖의 카드의
     * 취소는 여기서 남기지 않으므로 부른 쪽의 공통 입구가 남긴다.
     *
     * @param reason 사람이 적은 까닭. 없으면 null
     * @param via    사람에게 물은 길({@link WriteTrail#via}) — 확인 카드는 null
     * @return 거절의 줄을 여기서 남겼는가
     */
    public boolean decline(String tool, Map<String, Object> arguments, String reason, String actorUserId,
                           String via) {
        if (!ToolName.EXECUTE_SQL.matches(tool)) {
            return false;
        }
        Object sql = arguments == null ? null : arguments.get("sql");
        AgentWriteService writes = agentWriteService == null ? null : agentWriteService.getIfAvailable();
        if (writes == null || !(sql instanceof String text) || text.isBlank()) {
            return false;
        }
        DbSourceService sources = dbSourceService == null ? null : dbSourceService.getIfAvailable();
        DbSource connection = sources == null ? null
                : sources.defaultDbSourceForTurn(actorUserId).orElse(null);
        writes.declined(actorUserId, connection, text, reason, via == null ? WriteTrail.NONE : WriteTrail.via(via));
        return true;
    }

    private Object run(Long versionId, String cardTool, Map<String, Object> cardArguments, Map<String, String> secrets,
                       String actorUserId, List<IssuedSecret> issued, String via) {
        Map<String, Object> arguments = SettingBundle.currentCardArguments(cardTool, cardArguments);
        String tool = SettingBundle.currentCardTool(cardTool, arguments == null ? null : arguments.get("area"),
                settingAreas == null ? List.of() : settingAreas.orderedStream().toList());
        ToolName name;
        ToolSurface<AgentState> surface;
        Long standing;
        try {
            // 화면 도구가 받은 설정 영역의 카드도 여기서 적용한다 — 그 도구의 다른 카드는 제 길이 있다.
            name = ToolName.of(tool).filter(t -> CONFIRMED_TOOLS.contains(t) || BranchWriteTools.onArea(tool, arguments))
                    .orElseThrow(() ->
                    new BusinessException(ExceptionMessage.INVALID_INPUT, tool + " 은 확인 카드로 적용하는 편집이 아닙니다."));
            scopeGuard.requireVersion(versionId);
            Long universeId = settingService.requireUniverseIdOf(actorUserId);
            boolean writes = writesVersion(tool, arguments);
            LayerVersion version = requireOwnVersion(universeId, versionId, writes);
            standing = writes ? versionId : standingVersion(universeId, version);
            Set<QuviRole> roles = userRoleService.rolesOfUserId(actorUserId);
            // 영역 때문에만 실린 화면 도구의 카드는 그 영역의 카드라 영역이 역할을 다시 잰다.
            if (ToolAccess.of(name.wire(), roles) != ToolAccess.Access.LOAD
                    && !(BranchWriteTools.onArea(tool, arguments)
                    && ToolAccess.loadsForAreasOnly(name.wire(), roles))) {
                throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                        name.wire() + " 은 이 사람이 부를 수 없는 편집입니다 — Semantic Layer 정의는 Semantic Layer Editor 가 반영합니다.");
            }
            surface = componentFactory.getObject().buildBotToolSurface(
                    configProvider.buildPersonApplySurfaceConfiguration(actorUserId, standing));
            if (!surface.handler().handles(name.wire())) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        name.wire() + " 이 agent 에 붙어 있지 않아 적용할 수 없습니다.");
            }
        } catch (RuntimeException e) {
            // 공통 입구는 이 경로를 남기지 않는다 — 도구에 닿기 전에 막힌 누름은 여기서 남기지 않으면 어디에도 없다.
            ToolDispatcher.recordRefusedBeforeDispatch(auditLogService, actorUserId, tool, arguments, e.getMessage());
            throw e;
        }
        Map<String, Object> args = new LinkedHashMap<>(arguments == null ? Map.of() : arguments);
        args.put("confirm", true);
        AgentState state = new AgentState();
        state.setUserId(actorUserId);
        state.agentContext().setActingUserId(actorUserId);
        state.setVersionId(standing);
        state.setConfirmCardApply(true);
        state.setWriteVia(via);
        state.setCardSecrets(nonNull(secrets));
        state.setIssuedSecrets(issued);
        JsonNode response = parse(surface.handler().executeOnRequest(state,
                ToolCall.builder().name(name.wire()).arguments(args).build()));
        if (!response.path("success").asBoolean(false)) {
            String message = response.path("error").path("message").asText(null);
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, message != null ? message : response.toString());
        }
        return JsonMappers.DEFAULT.convertValue(response.path("data"), Object.class);
    }

    // 카드는 세운 대화의 Branch 에만 쓴다 — main 이나 남의 Universe 의 version 이면 아무것도 하지 않는다.
    private LayerVersion requireOwnVersion(Long universeId, Long versionId, boolean writable) {
        LayerVersion version = versionId == null ? null : versionQueryService.findVersionById(versionId).orElse(null);
        if (version == null || !Objects.equals(version.getUniverseId(), universeId)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이 Universe 의 Branch 가 아닙니다.");
        }
        if (writable) {
            versionWriteGuard.rejectIfNotWritable(version.getVersionId());
        }
        return version;
    }

    // Version 밖 카드가 설 version. 카드를 세운 뒤 그 Branch 가 병합·닫혔으면 그 version 의 배선·도구 행은 이미 지워져
    // 그 위에 세운 도구 면은 비고 필수 도구도 붙지 않는다 — 지금 main 에 선다. 그 카드가 Branch 에 쓰는 값을 실었으면 저장이
    // VersionWriteGuard 로 거절한다.
    private Long standingVersion(Long universeId, LayerVersion version) {
        if (version.getStatus() != LayerVersionStatus.MERGED && version.getStatus() != LayerVersionStatus.CLOSED) {
            return version.getVersionId();
        }
        return versionQueryService.getMainVersion(universeId).getVersionId();
    }

    private static Map<String, String> nonNull(Map<String, String> secrets) {
        Map<String, String> out = new LinkedHashMap<>();
        if (secrets != null) {
            secrets.forEach((k, v) -> {
                if (k != null && v != null) out.put(k, v);
            });
        }
        return out;
    }

    private static JsonNode parse(String raw) {
        try {
            return JsonMappers.DEFAULT.readTree(raw == null ? "{}" : raw);
        } catch (Exception e) {
            return JsonMappers.DEFAULT.createObjectNode().put("success", false);
        }
    }
}
