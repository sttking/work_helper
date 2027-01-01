package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ChangeEntry;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.EditExpressionArgs;
import com.daquv.quvi.agent.tool.dto.EditExpressionData;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.sl.manifest.SemanticService;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class ExpressionEditHandler extends AbstractToolHandler<ToolState, EditExpressionArgs> {

    private final SemanticLayerService semanticLayerService;
    private final SemanticExpressionRepository expressionRepository;
    private final SqlServiceFactory sqlServiceFactory;
    private final SemanticService semanticService;
    private final QuviRuntimeConfiguration config;
    private final EvalCaseImpactService evalCaseImpactService;

    public ExpressionEditHandler(SemanticLayerService semanticLayerService,
            SemanticExpressionRepository expressionRepository,
            SqlServiceFactory sqlServiceFactory,
            SemanticService semanticService,
            QuviRuntimeConfiguration config, EvalCaseImpactService evalCaseImpactService) {
        super(EditExpressionArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.expressionRepository = expressionRepository;
        this.sqlServiceFactory = sqlServiceFactory;
        this.semanticService = semanticService;
        this.config = config;
        this.evalCaseImpactService = evalCaseImpactService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_EXPRESSION.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditExpressionArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }

        if (args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required to identify the expression");
        }
        String name = args.name().trim();
        SemanticExpression entity = SemanticIdentityHelper
                .resolveExpression(expressionRepository, versionId, name).orElse(null);
        if (entity == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Expression not found with name: " + name
                            + ". Put the registered name (as GetTableSchema shows it) in 'name', the new name"
                            + " in 'newName' and the new SQL in 'newExpr'.");
        }
        Long expressionId = entity.getExpressionId();
        String beforeName = entity.getName();
        String beforeExpr = entity.getExpr();

        ExprEditDiff diff = ExprEditDiff.of(args.newName(), args.newExpr(), beforeName, beforeExpr);
        String newName = diff.newName();
        String newExpr = diff.newExpr();
        boolean nameChanged = diff.nameChanged();
        boolean exprChanged = diff.exprChanged();
        boolean beforeReferenceable = entity.isReferenceable();
        boolean referenceableChanged = args.referenceable() != null && args.referenceable() != beforeReferenceable;

        // no-op 단락: 제출값이 등록본과 동일하면 write/분석 round-trip 없이 교정형 신호로 거부한다.
        // 핵심은 현재 저장 name·expr 을 그대로 echo 하는 것 — LLM 이 "내 제출 == 저장본"을
        // 눈으로 확인해야 동일 edit 무한 재제출을 멈춘다. success:true 로
        // 돌리면 LLM 이 "처리됨"으로 오해해 루프가 끊기지 않는다.
        if (!nameChanged && !exprChanged && !referenceableChanged) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    ExprEditDiff.noOpMessage("expression", beforeName, beforeExpr));
        }

        SlExpressionDto dto = new SlExpressionDto();
        if (nameChanged) dto.setName(newName);
        if (exprChanged) dto.setExpr(newExpr);
        if (referenceableChanged) dto.setReferenceable(args.referenceable());
        // 이름을 바꾸면 이것들의 EXPRESSION('옛 이름') 이 함께 고쳐진다 — 바꾸기 전에 읽어 둔다.
        List<String> callers = nameChanged
                ? semanticLayerService.expressionCallers(entity.getVersionId(), beforeName) : List.of();

        SqlAnalysisService client =
                sqlServiceFactory.createSqlAnalysis(config, entity.getVersionId(), semanticService);
        SemanticExpression saved =
                semanticLayerService.updateExpression(entity.getVersionId(), expressionId, dto, client);
        // rename 이면 service 가 이 expr 주석의 자기 인용([[옛 이름]])도 새 이름으로 고쳐 저장한다 — 보고와 인용 검사는
        // 제출한 expr 이 아니라 저장된 expr 로 한다. 제출본으로 보면 이미 고쳐진 인용을 대상 없다고 경고하고, agent 는
        // 편집이 안 먹었다고 읽어 같은 호출을 되풀이한다.
        String savedExpr = exprChanged ? saved.getExpr() : null;

        List<ChangeEntry> changes = new ArrayList<>();
        if (nameChanged) {
            changes.add(ChangeEntry.edited("name", beforeName, newName));
        }
        if (exprChanged) {
            changes.add(ChangeEntry.edited("expr", beforeExpr, savedExpr));
        }
        if (referenceableChanged) {
            changes.add(ChangeEntry.edited("referenceable",
                    String.valueOf(beforeReferenceable), String.valueOf(args.referenceable())));
        }

        return ToolResponse.success(new EditExpressionData(
                "Expression updated successfully",
                nameChanged ? newName : beforeName,
                changes,
                DescriptionCitationWarnings.of(semanticLayerService, entity.getVersionId(),
                        exprChanged ? ExprComments.text(savedExpr) : null),
                AffectedEvalCases.of(evalCaseImpactService, impact -> impact.ofExpression(entity.getVersionId(),
                        exprChanged ? List.of(beforeExpr, newExpr) : List.of(beforeExpr), state.getUserId())),
                callers));
    }
}
