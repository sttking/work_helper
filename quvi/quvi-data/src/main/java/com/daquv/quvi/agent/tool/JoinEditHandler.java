package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ChangeEntry;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.EditJoinArgs;
import com.daquv.quvi.agent.tool.dto.EditJoinData;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.dto.sl.SlJoinDto;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.sl.manifest.SemanticService;

import java.util.ArrayList;
import java.util.List;

public class JoinEditHandler extends AbstractToolHandler<ToolState, EditJoinArgs> {

    private final SemanticLayerService semanticLayerService;
    private final SemanticJoinRepository joinRepository;
    private final SqlServiceFactory sqlServiceFactory;
    private final SemanticService semanticService;
    private final QuviRuntimeConfiguration config;
    private final EvalCaseImpactService evalCaseImpactService;

    public JoinEditHandler(SemanticLayerService semanticLayerService, SemanticJoinRepository joinRepository,
            SqlServiceFactory sqlServiceFactory, SemanticService semanticService,
            QuviRuntimeConfiguration config, EvalCaseImpactService evalCaseImpactService) {
        super(EditJoinArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.joinRepository = joinRepository;
        this.sqlServiceFactory = sqlServiceFactory;
        this.semanticService = semanticService;
        this.config = config;
        this.evalCaseImpactService = evalCaseImpactService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_JOIN.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditJoinArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        if (args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required to identify the join");
        }
        String name = args.name().trim();
        SemanticJoin before = SemanticIdentityHelper.resolveJoin(joinRepository, versionId, name).orElse(null);
        if (before == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Join not found with name: " + name
                    + ". Put the registered name (as GetTableSchema shows it) in 'name', the new name"
                    + " in 'newName' and the new SQL in 'newExpr'.");
        }
        String beforeName = before.getName();
        String beforeExpr = before.getExpr();

        ExprEditDiff diff = ExprEditDiff.of(args.newName(), args.newExpr(), beforeName, beforeExpr);
        String newName = diff.newName();
        String newExpr = diff.newExpr();
        boolean nameChanged = diff.nameChanged();
        boolean exprChanged = diff.exprChanged();

        // no-op 단락: 제출값이 등록본과 동일하면 write/분석 round-trip 없이 교정형 신호로 거부하고
        // 현재 저장 name·expr 을 echo 한다.
        if (!nameChanged && !exprChanged) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    ExprEditDiff.noOpMessage("join", beforeName, beforeExpr));
        }

        SlJoinDto dto = new SlJoinDto();
        if (nameChanged) dto.setName(newName);
        if (exprChanged) dto.setExpr(newExpr);

        SqlAnalysisService client =
                sqlServiceFactory.createSqlAnalysis(config, before.getVersionId(), semanticService);
        SemanticJoin saved = semanticLayerService.updateJoin(before.getVersionId(), before.getJoinId(), dto, client);
        // rename 이 고쳐 쓴 자기 인용까지 담긴 저장본으로 보고하고 검사한다 — ExpressionEditHandler 와 같다
        String savedExpr = exprChanged ? saved.getExpr() : null;

        List<ChangeEntry> changes = new ArrayList<>();
        if (nameChanged) changes.add(ChangeEntry.edited("name", beforeName, newName));
        if (exprChanged) changes.add(ChangeEntry.edited("expr", beforeExpr, savedExpr));

        return ToolResponse.success(new EditJoinData(
                "Join updated successfully",
                nameChanged ? newName : beforeName,
                changes,
                DescriptionCitationWarnings.of(semanticLayerService, before.getVersionId(),
                        exprChanged ? ExprComments.text(savedExpr) : null),
                AffectedEvalCases.of(evalCaseImpactService, impact -> impact.ofJoin(before.getVersionId(),
                        exprChanged ? List.of(beforeExpr, newExpr) : List.of(beforeExpr), state.getUserId()))));
    }
}
