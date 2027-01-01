package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.agent.tool.CodeMappingReadHandler.dataOf;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.agent.tool.dto.SemanticLayerViewArgs;
import com.daquv.quvi.agent.tool.settings.SemanticLayerSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.dto.sl.SlAccessRulePreviewDto;
import com.daquv.quvi.dto.sl.SlEncPreviewRequest;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.service.tool.ToolResponse;

/**
 * ListTables area semanticLayer 의 view — Semantic Layer 탐색기가 읽는 것을 화면과 같은 컨트롤러로 대화의 Version 에서 읽는다.
 * 읽는 역할은 영역이 이미 쟀고 컨트롤러가 Universe 를 다시 잰다. Universe 는 인자로 받지 않는다.
 *
 * <p>미리보기 둘은 쓰는 중인 값을 받아 저장 없이 보여 준다. 화면이 입력하는 동안 부르므로 사람에게 묻는 편집 도구의 op 가 아니라
 * 읽기 view 다 — 편집 도구는 호스트가 부를 때마다 사람에게 묻는다.
 */
public class SemanticLayerViews implements SettingAreaPart {

    static final String TABLES = "tables";
    static final String COLUMNS = "columns";
    static final String EXPRESSIONS = "expressions";
    static final String JOINS = "joins";
    static final String REFERENCE_GRAPH = "referenceGraph";
    static final String SOURCE_COMMENTS = "sourceComments";
    static final String MASK_FORMATS = "maskFormats";
    static final String MASK_FORMAT_PREVIEW = "maskFormatPreview";
    static final String ENCRYPTION_PREVIEW = "encryptionPreview";
    static final String ACCESS_RULES = "accessRules";
    static final String ACCESS_RULE_PREVIEW = "accessRulePreview";

    // 화면의 Masking Format 미리보기 요청은 읽는 역할이 아니라 쓰는 역할 줄에 걸려 Auditor 가 서지 못한다.
    private static final Set<QuviRole> FORMAT_PREVIEWERS = QuviRole.CURATORS;

    private final SemanticLayerController semanticLayer;

    public SemanticLayerViews(SemanticLayerController semanticLayer) {
        this.semanticLayer = semanticLayer;
    }

    @Override
    public String area() {
        return SemanticLayerSettingArea.NAME;
    }

    @Override
    public List<SettingAction> views() {
        return List.of(
                new SettingAction(TABLES, "Every Semantic Table with its tableId, physical coordinates (tableName, "
                        + "schemaName, dbName), universeSourceId and whether it is Unverified, ordered by name.",
                        List.of()),
                new SettingAction(COLUMNS, "Semantic Columns of every visibility (INCLUDED, EXCLUDED, DEPRECATED) "
                        + "with columnId, tableId, type, label, Notation and Masking settings — GetTableSchema leaves "
                        + "the EXCLUDED and DEPRECATED ones out. Without tableId every Semantic Table's, which is long: "
                        + "read in pieces with offset.", List.of(SettingField.of("tableId", "integer")
                        .note("one Semantic Table's columns: a tableId from view tables"),
                        SettingField.of("visibility", "string").oneOf(Arrays.stream(ColumnVisibility.values())
                                .map(Enum::name).toList()).note("only columns of this visibility; needs tableId"))),
                new SettingAction(EXPRESSIONS, "Every Expression with its expressionId, expr and whether SQL may "
                        + "call it (referenceable).", List.of()),
                new SettingAction(JOINS, "Every Join with its joinId and condition.", List.of()),
                new SettingAction(REFERENCE_GRAPH, "What references what: per Semantic Column id how many Expressions "
                        + "and Eval Cases use it; per Expression and per Join id the Semantic Columns and Semantic "
                        + "Tables it names and the names it could not resolve (unchecked). Read it before renaming or "
                        + "deleting.", List.of()),
                new SettingAction(SOURCE_COMMENTS, "The comments the source database holds for one Semantic Table and "
                        + "its columns, to compare with their descriptions; tracked is false when none were read.",
                        List.of(tableId())),
                new SettingAction(MASK_FORMATS, "The Masking Formats with the rule each is written as, and "
                        + "atRestKeyPresent: false when this deployment cannot raise a Semantic Column's Masking to "
                        + "Hide from everyone.", List.of()),
                new SettingAction(MASK_FORMAT_PREVIEW, "Applies a Masking Format being written to example values and "
                        + "returns what each would show. Saves nothing. Not open to an Auditor.",
                        List.of(SettingField.required("format", "string").note("a stored format string, or a rule "
                                + "object as view maskFormats shows one"),
                                SettingField.required("values", "array").note("example values to mask"))),
                new SettingAction(ENCRYPTION_PREVIEW, "For one Semantic Table on a gateway (PROXY) DB Source, the SQL "
                        + "its Encryption settings would send and the gateway request. Never runs the SQL.",
                        List.of(tableId(), SettingField.of("sql", "string").note("SQL to wrap; without it, a saved Gold SQL that "
                                        + "reads this Semantic Table"))),
                new SettingAction(ACCESS_RULES, "Access Rules configured on one Semantic Table.", List.of(tableId())),
                new SettingAction(ACCESS_RULE_PREVIEW, "Preview Access Rule shaping on one Semantic Table without saving.",
                        List.of(tableId(), SettingField.of("rules", "array").note("candidate rules to preview"),
                                SettingField.of("sqls", "array").note("SQLs to shape; omit to use Gold SQLs"),
                                SettingField.of("evalProfile", "string").note("optional Eval Profile name"))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        SemanticLayerViewArgs a = ReadToolResponse.bind(filters, SemanticLayerViewArgs.class);
        Long versionId = state.getVersionId();
        if (versionId == null && !MASK_FORMATS.equals(view) && !MASK_FORMAT_PREVIEW.equals(view)) {
            throw new ReadToolResponse.Rejected(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        return switch (view) {
            case TABLES -> ReadToolResponse.read(view, offset, () -> dataOf(semanticLayer.getSemanticTables(versionId)));
            case COLUMNS -> {
                ColumnVisibility visibility = visibility(a.visibility());
                if (a.tableId() == null && visibility != null) {
                    throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                            "view columns takes visibility only with tableId");
                }
                yield ReadToolResponse.read(view, offset, () -> a.tableId() == null
                        ? dataOf(semanticLayer.getAllColumns(versionId))
                        : dataOf(semanticLayer.getColumns(a.tableId(), versionId, visibility)));
            }
            case EXPRESSIONS -> ReadToolResponse.read(view, offset, () -> dataOf(semanticLayer.getExpressions(versionId)));
            case JOINS -> ReadToolResponse.read(view, offset, () -> dataOf(semanticLayer.getJoins(versionId)));
            case REFERENCE_GRAPH -> ReadToolResponse.read(view, offset,
                    () -> dataOf(semanticLayer.getReferenceGraph(versionId)));
            case SOURCE_COMMENTS -> {
                Long tableId = ReadToolResponse.require(view, "tableId", a.tableId());
                yield ReadToolResponse.read(view, offset, () -> dataOf(semanticLayer.getSourceComments(tableId, versionId)));
            }
            case MASK_FORMATS -> ReadToolResponse.read(view, offset, () -> {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("formats", dataOf(semanticLayer.getMaskFormats()));
                out.put("atRestKeyPresent", dataOf(semanticLayer.getMaskingCapability()).get("atRestKeyPresent"));
                return out;
            });
            case MASK_FORMAT_PREVIEW -> {
                if (QuviRole.expand(AuthContext.getCurrentRoles()).stream().noneMatch(FORMAT_PREVIEWERS::contains)) {
                    yield ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "A Masking Format preview is open to the "
                            + "people who edit the Semantic Layer (" + QuviRole.labelsOf(FORMAT_PREVIEWERS)
                            + "), as on the screen; view maskFormats lists the formats.");
                }
                if (a.format() == null || a.values() == null) {
                    throw new ReadToolResponse.Rejected(ToolResponse.MISSING_ARGUMENT,
                            "view " + view + " needs format and values (a list)");
                }
                Map<String, Object> body = new HashMap<>();
                body.put("format", a.format());
                body.put("values", a.values());
                yield ReadToolResponse.read(view, offset, () -> dataOf(semanticLayer.previewMaskFormat(body)));
            }
            case ACCESS_RULES -> {
                Long tableId = ReadToolResponse.require(view, "tableId", a.tableId());
                yield ReadToolResponse.read(view, offset,
                        () -> dataOf(semanticLayer.getAccessRuleConfig(tableId, versionId)));
            }
            case ACCESS_RULE_PREVIEW -> {
                Long tableId = ReadToolResponse.require(view, "tableId", a.tableId());
                SlAccessRulePreviewDto request = SlAccessRulePreviewDto.builder()
                        .rules(a.rules())
                        .sqls(a.sqls())
                        .evalProfile(a.evalProfile())
                        .build();
                yield ReadToolResponse.read(view, offset,
                        () -> dataOf(semanticLayer.previewAccessRules(tableId, versionId, request)));
            }
            default -> {
                Long tableId = ReadToolResponse.require(view, "tableId", a.tableId());
                SlEncPreviewRequest request = new SlEncPreviewRequest();
                request.setSql(a.sql());
                yield ReadToolResponse.read(view, offset,
                        () -> dataOf(semanticLayer.previewEnc(tableId, versionId, request)));
            }
        };
    }

    private static SettingField tableId() {
        return SettingField.required("tableId", "integer").note("a tableId from view tables");
    }

    private static ColumnVisibility visibility(String value) {
        String allowed = ReadToolResponse.oneOf("visibility", value,
                Arrays.stream(ColumnVisibility.values()).map(Enum::name).toList());
        return allowed == null ? null : ColumnVisibility.valueOf(allowed);
    }
}
