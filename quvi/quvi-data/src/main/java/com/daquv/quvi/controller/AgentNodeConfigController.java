package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.agent.NodeConfigEditService;
import com.daquv.quvi.service.agent.NodeContextView;
import com.daquv.quvi.service.agent.NodeContextViewService;
import com.daquv.quvi.service.agent.NodeConfigPatch;
import com.daquv.quvi.service.agent.NodeEditorService;
import com.daquv.quvi.service.agent.NodeEditorView;
import com.daquv.quvi.service.agent.NodeOverride;
import com.daquv.quvi.service.agent.NodeAgentGroup;
import com.daquv.quvi.service.context.ContextVersionResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;

/**
 * node 별 적용 설정 — 지금 이 Universe 의 각 node 에 무슨 프롬프트와 도구가 붙어 있는가, 그리고 그것을
 * 바꾸는 자리.
 *
 * <p>실행 토폴로지(순서·분기)는 여기 없다. 그것은 데이터가 아니라 코드 소관이다.
 *
 * <p>계약: 고를 수 있는 값은 전부 코어가 나열하고 코어가 검증한다. 이 표면이 자유 입력을 받으면
 * 오타가 저장되고 그 node 는 실행 시 로그 한 줄만 남기고 조용히 프롬프트 없이 돈다.
 */
@Slf4j
@RestController
@RequestMapping("/agent-nodes")
@RequiredArgsConstructor
public class AgentNodeConfigController {

    private final NodeConfigEditService nodeConfigEditService;
    private final NodeEditorService nodeEditorService;
    private final NodeContextViewService nodeContextViewService;
    private final SettingService settingService;
    private final UniverseScopeGuard scopeGuard;
    private final ContextVersionResolver versionResolver;

    /**
     * 이 Universe 의 node 전량 — Agent 별로 묶여 실행 순서대로. 꺼진 optional node 도 실린다.
     */
    @GetMapping
    public ResponseEntity<SuccessResponse<List<NodeAgentGroup>>> groups(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        // 읽기는 Agent 화면을 여는 사람 전부다 — 그 화면의 Decision Training 탭이 Node 의 켜짐을 이 목록에서 읽는다.
        // 고치는 것(POST)은 운영자에게 남는다.
        AuthContext.requireCurationReader();
        Long scope = requireOwnUniverse(universeId);
        if (versionId != null) scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(nodeEditorService.groups(scope, versionId)));
    }

    /** node 하나를 고치는 데 필요한 선택지 전부. 읽기다 — 꺼진 node 가 이 호출로 켜지지 않는다. */
    @GetMapping("/{nodeType}")
    public ResponseEntity<SuccessResponse<NodeEditorView>> editor(
            @PathVariable NodeType nodeType,
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        Long scope = requireOwnUniverse(universeId);
        if (versionId != null) scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(
                nodeEditorService.editor(scope, versionId, nodeType)));
    }

    /**
     * 그 node 가 실행 때 받는 것 — 걸린 본문·도구 적재(Resident/Deferred)·response format·custom context. 배선을
     * 고르면서 그 결과를 봐야 하므로 편집 창 옆에 선다. draft 인자는 아직 저장하지 않은 선택이다 — 저장하지 않는다.
     *
     * @param toolNames nullable. 있으면 그 목록(쉼표 구분, 빈 문자열은 없음)으로 푼다
     * @param residentTools nullable. 있으면 그 Resident 목록(쉼표 구분, 빈 문자열은 "전부 Deferred")으로 푼다
     * @param residentToolsDefault {@code true} 면 Resident 를 seed 기본값으로 푼다 — {@code residentTools} 보다 앞선다.
     *                             목록 칸 하나로는 "기본값을 따름" 과 "빈 목록" 이 갈리지 않는다
     */
    @GetMapping("/{nodeType}/context")
    public ResponseEntity<SuccessResponse<NodeContextView>> context(
            @PathVariable NodeType nodeType,
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId,
            @RequestParam(required = false) String systemPromptDescription,
            @RequestParam(required = false) String userPromptDescription,
            @RequestParam(required = false) String toolNames,
            @RequestParam(required = false) String residentTools,
            @RequestParam(required = false) Boolean residentToolsDefault) {
        AuthContext.requireCurationReader();
        Long scope = requireOwnUniverse(universeId);
        if (versionId != null) scopeGuard.requireVersion(versionId);
        List<String> tools = names(toolNames);
        NodeOverride resident = null;
        if (Boolean.TRUE.equals(residentToolsDefault) || residentTools != null) {
            resident = new NodeOverride();
            if (!Boolean.TRUE.equals(residentToolsDefault)) resident.setResidentTools(names(residentTools));
        }
        NodeConfigPatch draft = systemPromptDescription == null && userPromptDescription == null && tools == null
                && resident == null
                ? null : new NodeConfigPatch(userPromptDescription, systemPromptDescription, tools, resident);
        return ResponseEntity.ok(SuccessResponse.success(nodeContextViewService.view(
                scope, versionId, nodeType, draft, null)));
    }

    private static List<String> names(String commaSeparated) {
        return commaSeparated == null ? null
                : Arrays.stream(commaSeparated.split(",")).map(String::strip).filter(t -> !t.isEmpty()).toList();
    }

    /**
     * 편집기가 돌려보낸 것을 저장한다. 카탈로그에 없는 값은 거절이다.
     *
     * <p>함정: 꺼진 optional node 에 이것을 부르면 그 node 가 켜진다 — 행의 유무가 곧 on/off 다.
     * 빈 patch 로 부르는 것이 "켜기" 다.
     */
    @PostMapping("/{nodeType}")
    public ResponseEntity<SuccessResponse<NodeConfig>> save(
            @PathVariable NodeType nodeType,
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId,
            @RequestBody NodeConfigPatch patch) {
        AuthContext.requireUniverseAdminAccess();
        Long scope = requireOwnUniverse(universeId);
        if (versionId != null) scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(
                nodeEditorService.apply(scope, versionId, nodeType, patch)));
    }

    /** 선택 node 를 끈다. 필수 node 에는 이 경로가 없다 — 끄면 Agent이 안 돈다. */
    @PostMapping("/{nodeType}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(@PathVariable NodeType nodeType,
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireUniverseAdminAccess();
        if (!nodeType.isOptional()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "not an optional node: " + nodeType);
        }
        Long scope = requireOwnUniverse(universeId);
        if (versionId != null) scopeGuard.requireVersion(versionId);
        nodeConfigEditService.delete(scope, versionId != null ? versionId : versionResolver.mainOf(scope), nodeType);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    /**
     * 요청이 실어 온 Universe 를 그대로 믿지 않는다. 안 실어 오면 호출자의 Universe 로 해소하므로 게이트할
     * 대상이 없다 — 그 경우가 기본이고, 인자는 여러 Universe 를 오가는 System Admin 을 위한 것이다.
     */
    private Long requireOwnUniverse(Long universeId) {
        if (universeId == null) {
            return settingService.requireUniverseIdOf(AuthContext.getCurrentUserId());
        }
        scopeGuard.requireUniverse(universeId);
        return universeId;
    }
}
