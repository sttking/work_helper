package com.daquv.quvi.controller;

import java.util.ArrayList;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.decision.DecisionExampleDto;
import com.daquv.quvi.dto.decision.DecisionExamplePageDto;
import com.daquv.quvi.dto.decision.DecisionNodeDto;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.decision.DecisionNodeSpec;
import com.daquv.quvi.service.decision.DecisionNodes;
import com.daquv.quvi.service.decision.DecisionTrainingSetService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;

import lombok.RequiredArgsConstructor;

/**
 * Decision Training 화면이 읽는 Training Set. 읽기만 둔다 — 쓰기는 operator tools 와 확인 카드로만 한다.
 * 읽는 사람은 Semantic Layer 기록을 읽는 사람이다. Universe 는 호출자의 것이고, {@code universeId} 를 실으면 그 범위에 설 수 있는지 잰다.
 */
@RestController
@RequestMapping("/semantic-layer/decision-training")
@RequiredArgsConstructor
public class DecisionTrainingController {

    private final DecisionTrainingSetService trainingSet;
    private final UniverseScopeGuard scopeGuard;

    @GetMapping("/nodes")
    public ResponseEntity<SuccessResponse<List<DecisionNodeDto>>> nodes() {
        AuthContext.requireCurationReader();
        List<DecisionNodeDto> out = new ArrayList<>();
        for (DecisionNodeSpec spec : DecisionNodes.all()) {
            List<DecisionNodeDto.Choice> choices = new ArrayList<>();
            for (int i = 0; i < spec.labels().size(); i++) {
                choices.add(new DecisionNodeDto.Choice(spec.labels().get(i), spec.meanings().get(i)));
            }
            out.add(new DecisionNodeDto(spec.nodeType().name(), spec.questionType().name(), choices,
                    spec.inputFields(), spec.importsFromTrace(), spec.importsFromEvalCases()));
        }
        return ResponseEntity.ok(SuccessResponse.success(out));
    }

    @GetMapping("/examples")
    public ResponseEntity<SuccessResponse<DecisionExamplePageDto>> examples(
            @RequestParam(required = false) Long universeId, @RequestParam String nodeType,
            @RequestParam(required = false) Long versionId,
            @RequestParam(required = false) String status, @RequestParam(required = false) String answer,
            @RequestParam(required = false) String workflowId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(trainingSet.list(universe(universeId), version(versionId),
                node(nodeType), status, answer, workflowId, page, size)));
    }

    @GetMapping("/examples/{id}")
    public ResponseEntity<SuccessResponse<DecisionExampleDto>> example(@PathVariable Long id,
            @RequestParam(required = false) Long universeId, @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(trainingSet.view(universe(universeId), version(versionId), id)));
    }

    private Long universe(Long universeId) {
        if (universeId == null) {
            return scopeGuard.requireOwnUniverseId();
        }
        scopeGuard.requireUniverse(universeId);
        return universeId;
    }

    private Long version(Long versionId) {
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        return versionId;
    }

    private static NodeType node(String nodeType) {
        NodeType type = nodeType == null ? null : NodeType.byStoredName(nodeType);
        if (type == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "nodeType 이 올바르지 않습니다: " + nodeType);
        }
        return type;
    }

}
