package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolAuditNote;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.ImportTablesArgs;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.InformationSchemaController;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.dto.sl.SlDdlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlDdlImportRequest;
import com.daquv.quvi.dto.sl.SlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;

/**
 * ImportTables — Physical Table 을 Semantic Table 로 대화의 Branch 에 들이는 확인 카드: DB Source 에서(db), 작업 공간의 DDL 에서(ddl).
 * 첫 호출은 화면의 미리보기를 불러 카드에 싣고 아무것도 쓰지 않는다. 카드를 누른 사람의 호출만 화면과 같은 컨트롤러로 쓰고,
 * 역할·범위는 그 아래가 그 사람으로 다시 잰다. 표를 고르지 않은 db 는 카드 없이 Physical Table 목록을 읽는다
 * ({@link PhysicalTableListing}).
 *
 * <p>DDL 카드는 첫 호출이 읽은 파일의 지문을 싣는다 — 누를 때 파일이 바뀌었으면 쓰지 않는다. 사람이 본 것과 쓰이는 것이 같아야
 * 카드가 확인이다.
 */
public class ImportTablesHandler extends AbstractToolHandler<ToolState, ImportTablesArgs> {

    // 화면의 DDL 가져오기 요청이 받는 길이와 같다(SlDdlImportRequest) — 컨트롤러를 직접 부르면 그 검사가 서지 않는다.
    static final int MAX_DDL_CHARS = 2_000_000;
    static final int MAX_CHANGE_ROWS = 60;
    private static final int MAX_COLUMN_NAMES = 10;

    // Audit Log 에서 목록 읽기를 들이기와 가르는 표지 — AuditActionKind 의 규칙이 같은 글자로 이 줄을 조회로 센다.
    public static final String LISTING_NOTE = "listing=physicalTables";
    public static final String PREVIEW_NOTE = "preview=importTables";

    private final SemanticLayerController semanticLayer;
    private final PhysicalTableListing listing;
    private final UniverseService universes;
    private final DbSourceService dbSources;
    private final SessionWorkspaceService workspace;
    private final SettingService settingService;

    /** @param introspection null 이면 표를 고르지 않은 db 호출이 목록 대신 거절된다 */
    public ImportTablesHandler(SemanticLayerController semanticLayer,
                               InformationSchemaController introspection, UniverseService universes,
                               DbSourceService dbSources, SessionWorkspaceService workspace,
                               SettingService settingService) {
        super(ImportTablesArgs.class);
        this.semanticLayer = semanticLayer;
        this.listing = introspection == null ? null
                : new PhysicalTableListing(introspection, semanticLayer, universes, dbSources);
        this.universes = universes;
        this.dbSources = dbSources;
        this.workspace = workspace;
        this.settingService = settingService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.IMPORT_TABLES.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, ImportTablesArgs args) {
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        if (state.getVersionId() == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        String source = SemanticLayerOps.text(args.source());
        if (source == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "source is required: db or ddl");
        }
        source = source.toLowerCase(Locale.ROOT);
        if (!"db".equals(source) && !"ddl".equals(source)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "source is db or ddl");
        }
        if (Boolean.TRUE.equals(args.preview())) {
            return previewFromDb(state, args, universeId, source);
        }
        if ("db".equals(source) && SemanticLayerOps.names(args.tables()).isEmpty()) {
            return listPhysicalTables(state, args, universeId);
        }
        // 목록 말고는 Version 에 쓰는 들이기라 화면처럼 Editor 의 일이다. 목록은 Universe Admin 도 읽으므로 도구는 그 사람에게도
        // 실린다(ToolAccess) — 그래서 source 마다 여기서 잰다. 누를 때도 누른 사람으로 다시 잰다.
        if (!AuthContext.hasRole(QuviRole.SL_EDITOR)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Importing tables takes the "
                    + "Semantic Layer Editor role, as on the Semantic Layer screen — nothing was imported. Without it, "
                    + "source db without tables still lists the Physical Tables.");
        }
        if (!state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "An import is applied by a person pressing a "
                    + "card in the console conversation screen, so it cannot be done here. A person does it on the "
                    + "Semantic Layer screen.");
        }
        boolean apply = state.confirms(args.confirm());
        // 들이기는 대화의 Branch 에 쓰고 목록은 쓰지 않는다 — 이름으로는 갈리지 않으므로 dispatcher 대신 여기서 Branch 를 요구하고
        // 연다(BranchWriteTools.HANDLER_GATED). 카드가 싣는 versionId 가 그 Branch 이도록 versionId 를 읽기 전에 연다.
        String required = state.branchRequired();
        if (required != null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, required);
        }
        state.beforeBranchWrite();
        return "db".equals(source) ? fromDb(state, toolName, args, universeId, apply)
                : fromDdl(state, toolName, args, universeId, apply);
    }

    // 카드도 Branch 도 없이 들이면 바뀔 것만 읽는다 — 원본 DB 의 catalog 를 읽는 일이라 목록과 같이 Auditor 에게는 닫혀 있다.
    private String previewFromDb(ToolState state, ImportTablesArgs args, Long universeId, String source) {
        if (!"db".equals(source) || SemanticLayerOps.names(args.tables()).isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "preview reads what importing the named tables "
                    + "from a DB Source would change: pass source db and tables.");
        }
        if (QuviRole.expand(AuthContext.getCurrentRoles()).stream().noneMatch(QuviRole.CURATORS::contains)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "A preview of an import reads the source "
                    + "database's catalog, so it is open to the people who edit the Semantic Layer ("
                    + QuviRole.labelsOf(QuviRole.CURATORS) + "), as on the Semantic Layer screen.");
        }
        SemanticLayerOps.SourcePick pick =
                SemanticLayerOps.pickSource(universes, dbSources, universeId, args.dbSourceId());
        if (pick.error() != null) {
            return pick.error();
        }
        ToolAuditNote.add(PREVIEW_NOTE);
        SlImportRequest request = new SlImportRequest(pick.dbSourceId(), SemanticLayerOps.names(args.tables()),
                SemanticLayerOps.text(args.schema()), SemanticLayerOps.text(args.database()));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("dbSourceId", pick.dbSourceId());
        data.put("dbSource", pick.label());
        data.put("preview", SemanticLayerOps.dataOf(semanticLayer.previewImport(state.getVersionId(), request)));
        return ToolResponse.success(data);
    }

    private String listPhysicalTables(ToolState state, ImportTablesArgs args, Long universeId) {
        if (listing == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "The Physical Tables of a DB Source cannot be "
                    + "listed here; pass tables as the operator names them.");
        }
        SemanticLayerOps.SourcePick source =
                SemanticLayerOps.pickSource(universes, dbSources, universeId, args.dbSourceId());
        if (source.error() != null) {
            return source.error();
        }
        ToolAuditNote.add(LISTING_NOTE);
        return listing.list(state, universeId, source, args.schema(), args.query(), args.limit());
    }

    private String fromDb(ToolState state, String toolName, ImportTablesArgs args, Long universeId,
                          boolean apply) {
        SemanticLayerOps.SourcePick source =
                SemanticLayerOps.pickSource(universes, dbSources, universeId, args.dbSourceId());
        if (source.error() != null) {
            return source.error();
        }
        List<String> tables = SemanticLayerOps.names(args.tables());
        String schema = SemanticLayerOps.text(args.schema());
        String database = SemanticLayerOps.text(args.database());
        SlImportRequest request = new SlImportRequest(source.dbSourceId(), tables, schema, database);
        Long versionId = state.getVersionId();
        if (apply) {
            SlImportResultDto result = SemanticLayerOps.dataOf(semanticLayer.importFromDb(versionId, request));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Imported from " + source.label() + " into this Branch."
                    + SemanticLayerOps.introducedNote(result == null ? null : result.getNewValidationIssues()));
            data.put("result", result);
            return ToolResponse.success(data);
        }
        SlImportPreviewDto preview = SemanticLayerOps.dataOf(semanticLayer.previewImport(versionId, request));
        SlImportPreviewDto.Summary s = preview == null ? null : preview.getSummary();
        if (s == null || s.getNewTables() + s.getUpdateTables() + s.getUntrackedTables() == 0) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "Every named table is already in the Semantic Layer "
                    + "and matches " + source.label() + " — importing would change nothing.");
        }
        List<String> refusals = preview.getTables().stream()
                .map(SlImportPreviewDto.TablePreview::getNameRefusal).filter(Objects::nonNull).toList();
        if (!refusals.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "The import is refused as a whole while a new "
                    + "Semantic Table's name is taken, so no card was raised. Rename one side first, or leave these "
                    + "tables out: " + String.join("; ", refusals));
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        List<String> targets = new ArrayList<>();
        int unchanged = 0;
        for (SlImportPreviewDto.TablePreview t : preview.getTables()) {
            if ("UNCHANGED".equals(t.getStatus()) && !t.isCommentTrackingStarts()) {
                unchanged++;
                continue;
            }
            String name = t.getSemanticTableName() != null ? t.getSemanticTableName() : t.getTableName();
            targets.add(name);
            if (changes.size() < MAX_CHANGE_ROWS) {
                changes.add(tableChange(name, t));
            }
        }
        if (targets.size() > MAX_CHANGE_ROWS) {
            changes.add(notListed(targets.size() - MAX_CHANGE_ROWS));
        }
        if (unchanged > 0) {
            changes.add(ConfirmRequiredData.Change.of("import.matchingTables", null,
                    CardValue.word("value.import.leftAsIs", "n", unchanged)).unchanged());
        }
        cascade(changes, "import.cascadeExpressions", s.getCascadeExpressions());
        cascade(changes, "import.cascadeJoins", s.getCascadeJoins());
        if (s.getCascadeTests() > 0) {
            changes.add(ConfirmRequiredData.Change.of("import.cascadeTests", null,
                    CardValue.word("value.import.testsKept", "n", s.getCascadeTests())));
        }
        ImportTablesArgs card = new ImportTablesArgs("db", source.dbSourceId(), schema, database, tables, null,
                null, null, null, null, null, null);
        return ToolResponse.success(ConfirmRequiredData.forTableImport(targets, changes,
                CardSpeech.of(Said.of("lead.import.db", "source", source.label(), "n", targets.size()),
                        Said.of("effect.import.db")), state, toolName, card));
    }

    private static ConfirmRequiredData.Change tableChange(String name, SlImportPreviewDto.TablePreview t) {
        Said target = Said.of("item.semanticTableNamed", "name", name);
        if ("NEW".equals(t.getStatus())) {
            return ConfirmRequiredData.Change.named(target, null,
                    CardValue.word("value.import.newTable", "n", size(t.getNewColumns())));
        }
        List<Said> parts = new ArrayList<>();
        if (size(t.getNewColumns()) > 0) {
            parts.add(Said.of("value.import.newColumns", "n", size(t.getNewColumns()), "columns",
                    firstNames(t.getNewColumns().stream()
                            .map(SlImportPreviewDto.ColumnPreview::getColumnName).toList())));
        }
        if (size(t.getDeprecatedColumns()) > 0) {
            parts.add(Said.of("value.import.deprecatedColumns", "n", size(t.getDeprecatedColumns()), "columns",
                    firstNames(t.getDeprecatedColumns().stream()
                            .map(SlImportPreviewDto.DeprecatedPreview::getColumnName).toList())));
        }
        if (size(t.getCommentChanges()) > 0) {
            parts.add(Said.of("value.import.comments", "n", size(t.getCommentChanges())));
        }
        if (t.isCommentTrackingStarts()) {
            parts.add(Said.of("value.import.commentTracking"));
        }
        return ConfirmRequiredData.Change.named(target, CardValue.word("value.inSemanticLayer"),
                Said.all(parts.toArray(Said[]::new)));
    }

    private static String firstNames(List<String> names) {
        return String.join(", ", names.subList(0, Math.min(MAX_COLUMN_NAMES, names.size())))
                + (names.size() > MAX_COLUMN_NAMES ? ", …" : "");
    }

    private static void cascade(List<ConfirmRequiredData.Change> changes, String item, int n) {
        if (n > 0) {
            changes.add(ConfirmRequiredData.Change.of(item, CardValue.word("value.count", "n", n),
                    CardValue.word("value.deleted")));
        }
    }

    private static ConfirmRequiredData.Change notListed(int n) {
        return ConfirmRequiredData.Change.of("import.moreTables", null,
                CardValue.word("value.import.notListed", "n", n));
    }

    private String fromDdl(ToolState state, String toolName, ImportTablesArgs args, Long universeId,
                           boolean apply) {
        SemanticLayerOps.SourcePick source =
                SemanticLayerOps.pickSource(universes, dbSources, universeId, args.dbSourceId());
        if (source.error() != null) {
            return source.error();
        }
        SemanticLayerOps.WorkspaceText file = readFile(state, args, apply);
        if (file.error() != null) {
            return file.error();
        }
        if (apply) {
            String changed = SemanticLayerOps.changedSinceCard(file, args.sha256(), args.file());
            if (changed != null) {
                return changed;
            }
        }
        if (file.text().isBlank()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'" + args.file() + "' is empty.");
        }
        if (file.text().length() > MAX_DDL_CHARS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'" + args.file() + "' holds "
                    + file.text().length() + " characters; one DDL import takes at most " + MAX_DDL_CHARS
                    + " — split the DDL into several files and import them one by one.");
        }
        String schema = SemanticLayerOps.text(args.schema());
        String database = SemanticLayerOps.text(args.database());
        SlDdlImportRequest request = new SlDdlImportRequest(source.dbSourceId(), schema, database, file.text());
        Long versionId = state.getVersionId();
        if (apply) {
            SlImportResultDto result = SemanticLayerOps.dataOf(semanticLayer.importDdl(versionId, request));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("message", "Imported the DDL into this Branch; the new Semantic Tables are Unverified until "
                    + "ImportTables source db reads them from " + source.label() + "."
                    + SemanticLayerOps.introducedNote(result == null ? null : result.getNewValidationIssues()));
            data.put("result", result);
            return ToolResponse.success(data);
        }
        SlDdlImportPreviewDto preview = SemanticLayerOps.dataOf(semanticLayer.previewDdlImport(versionId, request));
        if (preview != null && preview.getRefusals() != null && !preview.getRefusals().isEmpty()) {
            StringBuilder sb = new StringBuilder("The DDL is refused as a whole, so nothing can be imported until these"
                    + " statements change (numbered from 1 in the file):");
            preview.getRefusals().forEach(r -> sb.append(" #").append(r.getStatement()).append(' ')
                    .append(r.getReason()).append(';'));
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, sb.toString());
        }
        List<SlDdlImportPreviewDto.TablePreview> tables = preview == null || preview.getTables() == null
                ? List.of() : preview.getTables();
        List<String> targets = new ArrayList<>();
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        int kept = 0;
        for (SlDdlImportPreviewDto.TablePreview t : tables) {
            String place = qualified(t);
            if (!"NEW".equals(t.getStatus())) {
                kept++;
                continue;
            }
            targets.add(place);
            if (changes.size() < MAX_CHANGE_ROWS) {
                changes.add(ConfirmRequiredData.Change.named(Said.of("item.semanticTableNamed", "name", place), null,
                        CardValue.word("value.import.newUnverifiedTable", "n", size(t.getColumns()))));
            }
        }
        if (targets.isEmpty()) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, tables.isEmpty()
                    ? "'" + args.file() + "' defines no table with CREATE TABLE — nothing would be imported."
                    : "Every table this DDL defines already has a Semantic Table — nothing would be added.");
        }
        if (targets.size() > MAX_CHANGE_ROWS) {
            changes.add(notListed(targets.size() - MAX_CHANGE_ROWS));
        }
        if (kept > 0) {
            changes.add(ConfirmRequiredData.Change.of("import.existingTables", null,
                    CardValue.word("value.import.leftAsIs", "n", kept)).unchanged());
        }
        if (preview.getIgnoredStatements() > 0) {
            changes.add(ConfirmRequiredData.Change.of("import.otherStatements", null,
                    CardValue.word("value.import.skipped", "n", preview.getIgnoredStatements())));
        }
        ImportTablesArgs card = new ImportTablesArgs("ddl", source.dbSourceId(), schema, database, null, null,
                null, args.file(), state.getSessionId(), file.sha256(), null, null);
        return ToolResponse.success(ConfirmRequiredData.forTableImport(targets, changes,
                CardSpeech.of(Said.of("lead.import.ddl", "file", args.file(), "n", targets.size()),
                                Said.of("effect.import.ddl", "source", source.label()))
                        .forAgent("ImportTables source db is that import."), state, toolName, card));
    }

    private static String qualified(SlDdlImportPreviewDto.TablePreview t) {
        StringBuilder sb = new StringBuilder();
        if (t.getDatabase() != null && !t.getDatabase().isBlank()) sb.append(t.getDatabase()).append('.');
        if (t.getSchema() != null && !t.getSchema().isBlank()) sb.append(t.getSchema()).append('.');
        return sb.append(t.getTableName()).toString();
    }

    // 카드를 세우는 호출은 그 대화의 작업 공간을, 누른 호출은 카드가 실은 작업 공간을 읽는다 — 누른 호출의 state 에는 대화가 없다.
    private SemanticLayerOps.WorkspaceText readFile(ToolState state, ImportTablesArgs args,
                                                    boolean apply) {
        String sessionId = apply ? args.sessionId() : state.getSessionId();
        return SemanticLayerOps.readWorkspaceText(workspace, state.getUserId(), sessionId, args.file());
    }

    private static int size(List<?> list) {
        return list == null ? 0 : list.size();
    }
}
