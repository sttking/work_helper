package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ChangeEntry;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.AddExpressionArgs;
import com.daquv.quvi.agent.tool.dto.AddExpressionData;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.manifest.SemanticService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ExpressionAddHandler extends AbstractToolHandler<ToolState, AddExpressionArgs> {

    private final SemanticLayerService semanticLayerService;
    private final NewItemIdentity newItemIdentity;
    private final SqlServiceFactory sqlServiceFactory;
    private final SemanticService semanticService;
    private final QuviRuntimeConfiguration config;

    public ExpressionAddHandler(SemanticLayerService semanticLayerService,
            NewItemIdentity newItemIdentity,
            SqlServiceFactory sqlServiceFactory,
            SemanticService semanticService,
            QuviRuntimeConfiguration config) {
        super(AddExpressionArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.newItemIdentity = newItemIdentity;
        this.sqlServiceFactory = sqlServiceFactory;
        this.semanticService = semanticService;
        this.config = config;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.ADD_EXPRESSION.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, AddExpressionArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        if (args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required");
        }
        if (args.expr() == null || args.expr().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'expr' is required");
        }

        String name = args.name().trim();
        String expr = args.expr().trim();
        String taken = newItemIdentity.takenOn(versionId, toolName, Map.of("name", name));
        if (taken != null) {
            return ToolResponse.error(ToolResponse.DUPLICATE_NAME,
                    taken + " To modify an existing Expression, use editExpression with this name;"
                            + " otherwise pick another name.");
        }

        SlExpressionDto dto = new SlExpressionDto();
        dto.setName(name);
        dto.setExpr(expr);
        dto.setReferenceable(Boolean.TRUE.equals(args.referenceable()));

        SqlAnalysisService client =
                sqlServiceFactory.createSqlAnalysis(config, versionId, semanticService);
        semanticLayerService.createExpression(versionId, dto, client);

        List<ChangeEntry> changes = new ArrayList<>();
        changes.add(ChangeEntry.added("name", name));
        changes.add(ChangeEntry.added("expr", expr));
        boolean referenceable = Boolean.TRUE.equals(args.referenceable());
        if (referenceable) {
            changes.add(ChangeEntry.added("referenceable", "true"));
        }

        return ToolResponse.success(new AddExpressionData(
                "Expression created successfully",
                name,
                changes,
                DescriptionCitationWarnings.of(semanticLayerService, versionId, ExprComments.text(expr)),
                referenceable ? "EXPRESSION('" + name + "')" : null));
    }
}
