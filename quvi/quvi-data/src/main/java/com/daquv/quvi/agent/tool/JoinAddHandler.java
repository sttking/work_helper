package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ChangeEntry;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.AddJoinArgs;
import com.daquv.quvi.agent.tool.dto.AddJoinData;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.dto.sl.SlJoinDto;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.manifest.SemanticService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class JoinAddHandler extends AbstractToolHandler<ToolState, AddJoinArgs> {

    private final SemanticLayerService semanticLayerService;
    private final NewItemIdentity newItemIdentity;
    private final SqlServiceFactory sqlServiceFactory;
    private final SemanticService semanticService;
    private final QuviRuntimeConfiguration config;

    public JoinAddHandler(SemanticLayerService semanticLayerService, NewItemIdentity newItemIdentity,
            SqlServiceFactory sqlServiceFactory, SemanticService semanticService,
            QuviRuntimeConfiguration config) {
        super(AddJoinArgs.class);
        this.semanticLayerService = semanticLayerService;
        this.newItemIdentity = newItemIdentity;
        this.sqlServiceFactory = sqlServiceFactory;
        this.semanticService = semanticService;
        this.config = config;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.ADD_JOIN.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, AddJoinArgs args) {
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
                    taken + " To modify an existing Join, use editJoin with this name;"
                            + " otherwise pick another name.");
        }

        SlJoinDto dto = new SlJoinDto();
        dto.setName(name);
        dto.setExpr(expr);

        SqlAnalysisService client =
                sqlServiceFactory.createSqlAnalysis(config, versionId, semanticService);
        semanticLayerService.createJoin(versionId, dto, client);

        List<ChangeEntry> changes = new ArrayList<>();
        changes.add(ChangeEntry.added("name", name));
        changes.add(ChangeEntry.added("expr", expr));

        return ToolResponse.success(new AddJoinData(
                "Join created successfully",
                name,
                changes,
                DescriptionCitationWarnings.of(semanticLayerService, versionId, ExprComments.text(expr))));
    }
}
