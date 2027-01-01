package com.daquv.quviagent.runtime.tool;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.WorkspaceDocxWriter;
import com.daquv.quviagent.workspace.WorkspaceFileKinds;
import com.daquv.quviagent.workspace.WorkspaceHtmlData;
import com.daquv.quviagent.workspace.WorkspaceJsSyntax;
import com.daquv.quviagent.workspace.WorkspacePptxWriter;
import com.daquv.quviagent.workspace.WorkspaceResultTable;
import com.daquv.quviagent.workspace.WorkspaceTemplateFiller;
import com.daquv.quviagent.workspace.WorkspaceWhiteboard;
import com.daquv.quviagent.workspace.WorkspaceXlsxWriter;
import com.daquv.quviagent.workspace.WriteFileArgs;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * WriteFile — 셸(Bash)이 만들지 못하는 파일을 작업 공간의 {@code outputs/} 에 쓴다. 형식은 확장자가 정한다: xlsx·docx·pptx 는
 * 고정 모듈이 표·블록·슬라이드에서 쓴다(모델이 바이너리를 만들지 않는다). {@code template} 을 주면 올린 양식을 복사해 값만
 * 채운다. {@code .html} 은 셸로 쓴 쪽에 Data Endpoint 의 행을 끼운다. 글 파일은 셸이 쓴다 — 여기서는 거절한다.
 *
 * <p>{@code placements}(답의 결과 표를 양식에 놓기)와 {@code endpoints}(Data Endpoint 의 행을 .html 에 끼우기)는 행이 붙은 서버에
 * 있어서 그 도구({@link DataAccess})가 이 턴에 있을 때만 받고 모델에게 보인다 — 없으면 거절하고 도구 설명에도 싣지 않는다. 행은
 * 모델을 거치지 않고 서버에서 파일로 간다.
 */
public final class WriteFileTool implements ToolHandler {

    public static final String NAME = "WriteFile";

    static final int MAX_ENDPOINTS = 10;

    private static final Logger log = LoggerFactory.getLogger(WriteFileTool.class);
    private static final String WHITEBOARD = "excalidraw";
    private static final Set<String> OFFICE = Set.of("xlsx", "docx", "pptx");
    /** 양식으로 받아 채우는 것 — pdf 와 hwpx 는 새로 만들지 않는다. */
    private static final Set<String> TEMPLATES = Set.of("xlsx", "docx", "pptx", "hwpx", "pdf", WHITEBOARD);

    private static final String PLACEMENTS_SCHEMA = """
            {"type":"array","maxItems":50,"items":{"type":"object","required":["workflowId","index","sheet","at"],"properties":{"workflowId":{"type":"string","description":"With index: a result table of a data answer (its workflowId and index)"},"index":{"type":"integer","minimum":0},"sheet":{"type":"string"},"at":{"type":"string","pattern":"^[A-Z]{1,3}[0-9]{1,7}$","description":"Top-left value cell"},"where":{"type":"object","additionalProperties":{"type":["string","number","boolean"]},"description":"Column = value, all must hold; default every row"},"select":{"type":"array","items":{"type":"string"},"description":"No pivot: columns left to right; default all"},"pivot":{"type":"object","required":["rows","columns","values"],"description":"Value grid only","properties":{"rows":{"type":"string"},"columns":{"type":"string"},"values":{"type":"string"},"rowOrder":{"type":"array","items":{"type":["string","number"]}},"columnOrder":{"type":"array","items":{"type":["string","number"]}}}}}}}
            """;
    private static final String ENDPOINTS_SCHEMA = """
            {"type":"array","maxItems":10,"uniqueItems":true,"items":{"type":"string","description":"endpointId of a Data Endpoint"},"minItems":1}
            """;
    private static final String SHAPES_SCHEMA = """
            {"type":"array","minItems":1,"maxItems":500,"description":".excalidraw: what to draw, change or remove, on the file as it stands; everything not named stays","items":{"type":"object","properties":{"id":{"type":"string","description":"Of a shape there: only the fields given change. A new one: your own name for it, to join arrows to, or none"},"type":{"type":"string","enum":["rectangle","ellipse","diamond","text","arrow","line","frame"],"description":"For a new shape"},"x":{"type":"number"},"y":{"type":"number","description":"Top-left corner, y growing down; needed for a new shape other than an arrow or line"},"width":{"type":"number","description":"Default 180; a text wraps at it"},"height":{"type":"number","description":"Default 80; grows to hold its text"},"text":{"type":"string","description":"In the shape, on the arrow, or the text itself; empty takes a label away"},"from":{"type":"string","description":"Arrow: id it leaves"},"to":{"type":"string","description":"Arrow: id it reaches"},"points":{"type":"array","items":{"type":"array","items":{"type":"number"},"minItems":2,"maxItems":2},"description":"Arrow or line: [x, y] it passes, when from and to alone do not say it"},"color":{"type":"string","description":"Line and text, #rrggbb"},"fill":{"type":"string","description":"#rrggbb or transparent"},"fontSize":{"type":"number","default":20},"dashed":{"type":"boolean"},"remove":{"type":"boolean"}}}}
            """;
    private static final String LIMIT_SCHEMA = """
            {"type":"integer","minimum":1,"maximum":1000,"default":200,"description":"Rows per endpoint"}
            """;

    /**
     * 이 턴에 붙은 서버가 내놓는 것 — 서버가 밝힌 도구의 모양으로 찾되, 사람이 자기 것으로 등록한 서버의 도구는 보지 않는다.
     * {@code placements} 는 결과 표의 page 도구가, {@code endpoints} 는 Data Endpoint 의 행을 내는 도구와 그 목록 도구가 함께 있을 때만 선다.
     *
     * @param pageTool     결과 표의 page 도구({@link ResultTables#isPageTool}). 없으면 null
     * @param endpointTool {@code endpointId} 를 받아 그 행을 내는 도구({@link DataEndpointRows#isRowsTool}). 없으면 null
     * @param listTool     Data Endpoint 목록을 내는 도구({@link DataEndpointRows#isListTool}). endpointTool 이 있으면 있다
     * @param maxRows placements 가 한 표에서 읽는 행의 상한
     */
    public record DataAccess(ToolGate gate, String pageTool, String endpointTool, String listTool, int maxRows) {

        /** @return 둘 다 설 수 없으면 null */
        public static DataAccess of(ToolGate gate, Collection<McpToolSpec> offered, Predicate<String> disabled,
                                    int maxRows) {
            List<McpToolSpec> on = offered.stream()
                    .filter(t -> !disabled.test(t.name()) && !gate.ofOwnServer(t.name())).toList();
            String page = ResultTables.pageTool(on);
            // 데이터를 바꾸는 endpoint 는 부르면 그 자리에서 바꾼다 — 그것을 가려내는 것은 목록뿐이라 목록 없이는 부르지 않는다.
            String list = on.stream().filter(DataEndpointRows::isListTool).map(McpToolSpec::name).findFirst()
                    .orElse(null);
            String rows = list == null ? null : on.stream().filter(DataEndpointRows::isRowsTool)
                    .map(McpToolSpec::name).findFirst().orElse(null);
            if (page == null && rows == null) {
                return null;
            }
            return new DataAccess(gate, page, rows, rows == null ? null : list, maxRows);
        }

        public boolean placements() {
            return pageTool != null;
        }

        public boolean endpoints() {
            return endpointTool != null;
        }
    }

    private final SessionWorkspaceService files;
    private final String userId;
    private final String sessionId;
    private final DataAccess data;

    public WriteFileTool(SessionWorkspaceService files, String userId, String sessionId) {
        this(files, userId, sessionId, null);
    }

    /** @param data null 이면 결과 행을 내는 서버가 없다 — {@code placements}·{@code endpoints} 를 거절한다 */
    public WriteFileTool(SessionWorkspaceService files, String userId, String sessionId, DataAccess data) {
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
        this.data = data;
    }

    public static ToolDefinition definition() {
        return definition(null);
    }

    /** @param data 이 턴에 붙은 서버가 내놓는 것 — 없으면 그 인자와 설명을 모델에게 싣지 않는다 */
    public static ToolDefinition definition(DataAccess data) {
        boolean placements = data != null && data.placements();
        boolean endpoints = data != null && data.endpoints();
        Map<String, Object> scalar = Map.of("type", List.of("string", "number", "boolean", "null"));
        Map<String, Object> rows = Map.of("type", "array", "items", Map.of("type", "array", "items", scalar));
        Map<String, Object> strings = Map.of("type", "array", "items", Map.of("type", "string"));
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", Map.of("type", "string", "pattern", "\\.[A-Za-z0-9]+$",
                "description", "Under outputs/, folders allowed; with template, its extension"));
        props.put("sheets", Map.of("type", "array", "minItems", 1, "items", Map.of("type", "object",
                "required", List.of("rows"), "properties", Map.of(
                        "name", Map.of("type", "string", "maxLength", 31), "columns", strings, "rows", rows,
                        "numberColumns", Map.of("type", "array", "items", Map.of("type", "string"),
                                "description", "Columns written as numbers; other cells are text, keeping leading zeros")))));
        props.put("blocks", Map.of("type", "array", "minItems", 1, "items", Map.of("type", "object",
                "required", List.of("kind"), "properties", Map.of(
                        "kind", Map.of("type", "string", "enum", List.of("heading", "paragraph", "bullets", "table")),
                        "level", Map.of("type", "integer", "minimum", 1, "maximum", 3, "default", 1),
                        "text", Map.of("type", "string"), "items", strings, "columns", strings, "rows", rows))));
        props.put("slides", Map.of("type", "array", "minItems", 1, "maxItems", 60, "items", Map.of("type", "object",
                "required", List.of("title"), "properties", Map.of(
                        "title", Map.of("type", "string"),
                        "bullets", Map.of("type", "array", "items", Map.of("type", "string"), "maxItems", 8),
                        "columns", strings,
                        "rows", Map.of("type", "array", "items", Map.of("type", "array", "items", scalar), "maxItems", 15),
                        "notes", Map.of("type", "string")))));
        props.put("template", Map.of("type", "string", "description", ".xlsx, .docx, .pptx, .hwpx, .pdf or .excalidraw from ls, as-is"));
        props.put("cells", Map.of("type", "array", "maxItems", 2000,
                "description", "New .xlsx: formulas and single cells written over sheets. .xlsx template"
                        + (placements ? "; after placements" : ""),
                "items", Map.of("type", "object", "required", List.of("sheet", "ref"), "properties", Map.of(
                        "sheet", Map.of("type", "string", "description", "As named in sheets, or in the template's <file>.<sheet>.csv"),
                        "ref", Map.of("type", "string", "pattern", "^[A-Z]{1,3}[0-9]{1,7}$"),
                        "value", Map.of("type", List.of("string", "number", "boolean"),
                                "description", "Codes with leading zeros as strings"),
                        "formula", Map.of("type", "string", "description", "Instead of value: SUM(B2:E2)")))));
        props.put("insert", Map.of("type", "array", "minItems", 1, "maxItems", 100,
                "description", ".xlsx template: empty rows or columns put in before cells" + (placements ? " and placements" : "")
                        + ", whose addresses are those after it",
                "items", Map.of("type", "object", "required", List.of("sheet", "at"), "properties", Map.of(
                        "sheet", Map.of("type", "string"),
                        "at", Map.of("type", "string", "pattern", "^([A-Z]{1,3}|[0-9]{1,7})$",
                                "description", "Row number (\"7\") or column letter (\"E\") of the template as it is; the new ones come before it"),
                        "count", Map.of("type", "integer", "minimum", 1, "default", 1)))));
        props.put("replacements", Map.of("type", "array", "maxItems", 500,
                "description", ".docx, .pptx or .hwpx template, tables and text boxes too",
                "items", Map.of("type", "object", "required", List.of("find", "replace"), "properties", Map.of(
                        "find", Map.of("type", "string", "minLength", 1,
                                "description", "As the template's .md shows it; every occurrence"),
                        "replace", Map.of("type", "string")))));
        props.put("fields", Map.of("type", "array", "minItems", 1, "maxItems", 500,
                "description", ".pdf template with form fields",
                "items", Map.of("type", "object", "required", List.of("name", "value"), "properties", Map.of(
                        "name", Map.of("type", "string", "description", "As under Form fields in the template's .md"),
                        "value", Map.of("type", List.of("string", "number", "boolean"))))));
        Map<String, Object> steps = Map.of("type", "integer", "default", 0);
        props.put("tableEdits", Map.of("type", "array", "minItems", 1, "maxItems", 200,
                "description", ".docx, .pptx or .hwpx template: rows and columns put into its tables, and single cells written; .pdf template: set_cell only, into a blank cell of a table drawn with lines",
                "items", Map.of("type", "object", "required", List.of("op", "cell"), "properties", Map.of(
                        "op", Map.of("type", "string", "enum", List.of("insert_row", "insert_column", "set_cell")),
                        "cell", Map.of("type", "string", "minLength", 1,
                                "description", "The whole text of a cell in the template as it is, by which the place is found"),
                        "nth", Map.of("type", "integer", "minimum", 1, "description", "Which one, when several cells read so"),
                        "right", steps, "down", steps,
                        "side", Map.of("type", "string", "enum", List.of("before", "after"), "default", "after"),
                        "lines", Map.of("type", "array", "description", "Per new row its texts from the left, or per new column from the top, rows and columns added by earlier edits counted",
                                "items", strings),
                        "text", Map.of("type", "string", "description", "For set_cell")))));
        props.put("shapes", schema(SHAPES_SCHEMA));
        if (placements) {
            props.put("placements", schema(PLACEMENTS_SCHEMA));
        }
        if (endpoints) {
            props.put("endpoints", schema(ENDPOINTS_SCHEMA));
            props.put("limit", schema(LIMIT_SCHEMA));
        }
        return ToolDefinition.builder().name(NAME)
                .description(description(placements, endpoints))
                .parameters(DeclaredArguments.closed(
                        Map.of("type", "object", "required", List.of("name"), "properties", props)))
                .build();
    }

    private static String description(boolean placements, boolean endpoints) {
        StringBuilder d = new StringBuilder("Writes a file the shell cannot make under outputs/ — Excel, Word or PowerPoint, "
                + "a filled-in form or a changed document (PDF forms and Hangul .hwpx too), an Excalidraw whiteboard" + (endpoints ? ", or Data Endpoint rows put into an HTML page" : "")
                + " — overwriting a same-named file without asking (the version before this turn is kept in the folder \"earlier versions\" beside it); "
                + "files created or changed are attached under the answer when the turn ends. Text files (csv, json, md, "
                + "html, js …) are written with Bash. The extension picks the argument: .xlsx sheets, .docx blocks, .pptx "
                + "slides, .excalidraw shapes" + (endpoints ? ", .html endpoints" : "") + ". A new .xlsx takes its formulas in the same call, in cells: "
                + "a row of sheets is values only, and with columns given the first of rows is row 2. To fill a form, pass it as template (a copy keeps "
                + "its formatting, formulas and charts; the template is unchanged) after reading its extracted text with "
                + "Bash, and write only into cells and text you have read; a file written earlier under outputs/ can be "
                + "the template, so a form can be filled over several calls. Absent find texts are listed in notFound (the "
                + "rest still apply), overwritten formula cells in overwroteFormulas. To add a row or column to an .xlsx, use "
                + "insert: it moves every formula, chart, merge and rule along, which a script with openpyxl does not. New cells take the "
                + "formatting of the row or column before them and the formulas that run through it (formulasFilled). A range that ended "
                + "right before the new ones now takes them in (rangesGrown); one in rangesNotGrown does not. A formula that "
                + "went on from the line before, as a running balance, now goes on from the last new one (formulasRelinked); one in "
                + "formulasNotRelinked still reads the line before the new ones. Check all four, and correct one that is wrong with a "
                + "cell's formula. In a .docx, .pptx or .hwpx use tableEdits for a row, a column or one cell of a table: a place is named by the "
                + "text of a cell, and right and down go on from there (the empty cell beside a label, the total of a row). An \"\" "
                + "after the last line of a merged group lets the group grow (mergedCellsGrown). Nothing is "
                + "recalculated there: write each total that changes with set_cell. A Hangul document is changed as an .hwpx template, never "
                + "made new; an .hwp is made into an .hwpx first (hwp2hwpx in Bash, where the sandbox has it). A .pdf form takes fields where its .md lists Form fields, and "
                + "otherwise tableEdits with set_cell for the blank cells of its tables; its own text is not changed. In the answer notCalculated are "
                + "total fields to write yourself and textCutOff fields too small to show their text. "
                + "Draw and change an .excalidraw with shapes, never by writing its JSON: the user may be drawing on it, and this changes "
                + "only what you name on the file as it stands. A label, and the arrows joined to a shape, follow it when it moves, and go or come "
                + "loose when it is removed. To change a whiteboard the user attached, give it as template; the changed one is a new file. "
                + "Take ids from LookAtCanvas, and look again after a change. ");
        if (placements) {
            d.append("To put the rows of a data answer's result table (its workflowId and index) into an .xlsx form, use placements rather than cells: the server "
                    + "writes them from the answer, masked as there, without you reading or copying them; where splits "
                    + "the rows and pivot spreads them into the form's row and column order, so one answer fills repeated "
                    + "blocks; columns are named by the result's column name or label. Write labels such as a block's "
                    + "heading with cells. Other rows are written out as arguments: save a result table as a new file "
                    + "with SaveResultToFile, where attached; with too many rows to write out, tell the user the count "
                    + "rather than writing fewer. ");
        } else {
            d.append("Rows are written out as arguments: with too many rows to write out, tell the user the count rather "
                    + "than writing fewer. ");
        }
        if (endpoints) {
            d.append("An .html page is written with Bash and must be self-contained (no CDN, web fonts or fetch; charts "
                    + "in inline SVG or canvas 2D); it gets data here from endpoints: each Data Endpoint runs now as this "
                    + "user and its masked rows are put into the page, without passing through the conversation, as "
                    + "window.quvi.endpoints[endpointId] ({columns:[{name,type}], rows:[{columnName:value}], rowCount, "
                    + "truncated, executedAt}), also a Promise from window.quvi.endpoint(endpointId). A page carries at "
                    + "most " + MAX_ENDPOINTS + ". They are a snapshot: one already in the page is replaced in place, a "
                    + "new one is appended, others keep their rows — call again to refresh. If any endpoint fails, the "
                    + "page is not changed. A page of several files keeps them in one folder, referenced by relative "
                    + "path; each reaches the user as a separate download named by its last segment. ");
        }
        d.append("Returns name and sizeBytes, cellsSet, replacements or tableEdits for a template (belowSlideMm: the table now runs off its slide by that much)");
        if (placements) {
            d.append(", per placement its rows and cellsSet, and for a pivot emptyCells left blank for lack of a row "
                    + "(keys with no row at all in missingRows/missingColumns) and result keys not in "
                    + "rowOrder/columnOrder, not written (droppedRows/droppedColumns), with truncated when only the first "
                    + "rows were read: tell the user what is missing");
        }
        if (endpoints) {
            d.append("; rowCount and truncated per endpoint, and for an .html syntaxErrors (line, message, text) where a "
                    + "browser would stop reading a script");
        }
        return d.append(".").toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> schema(String json) {
        try {
            return JsonMappers.DEFAULT.readValue(json, Map.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("WriteFile schema is not JSON", e);
        }
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        WriteFileArgs args;
        try {
            args = JsonMappers.DEFAULT.convertValue(arguments, WriteFileArgs.class);
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.ARGS_PARSE_ERROR, "args parse failed: " + e.getMessage());
        }
        if (args == null || args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "name is required, with an extension (e.g. result.xlsx)");
        }
        boolean fromTemplate = args.template() != null && !args.template().isBlank();
        Set<String> endpointIds = new LinkedHashSet<>(args.endpoints() == null ? List.of() : args.endpoints());
        String name = args.name();
        try {
            name = SessionWorkspaceService.outputPath(args.name());
            String ext = WorkspaceFileKinds.extensionOf(name);
            String refused = refusal(args, name, ext, fromTemplate, endpointIds);
            if (refused != null) {
                return refused;
            }
            Map<String, Object> result = new LinkedHashMap<>();
            Built built;
            if (WHITEBOARD.equals(ext)) {
                return whiteboard(args, name, fromTemplate);
            }
            if (fromTemplate) {
                built = fromTemplate(control, args, ext, result);
            } else if (OFFICE.contains(ext)) {
                built = officeBytes(args, ext, result);
            } else if (isHtml(ext)) {
                built = endpointsInto(control, args, name, endpointIds, result);
            } else {
                built = Built.refused(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, unsupported(name)));
            }
            if (built.error() != null) {
                return built.error();
            }
            Workspace.Entry e = files.write(userId, sessionId, name, built.bytes());
            result.put("name", e.name());
            result.put("sizeBytes", e.sizeBytes());
            // 양식의 보고가 단 note(덜 읽은 placement, 양식에 없는 글)를 덮지 않는다 — 모델이 사람에게 알릴 말이다.
            result.merge("note", "Attached under your answer as a download when this turn ends.",
                    (filled, attached) -> filled + " " + attached);
            return ToolResponse.success(result);
        } catch (WorkspaceResultTable.Unreadable e) {
            return ToolResponse.error(e.code(), unwritten(e.code(), e.getMessage()));
        } catch (WorkspaceHtmlData.Unrunnable e) {
            return ToolResponse.error(e.code(), e.getMessage());
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        } catch (IOException | UncheckedIOException e) {
            log.warn("WriteFile '{}' failed: {}", name, e.toString());
            return ToolResponse.error(ToolResponse.FILE_WRITE_ERROR,
                    "Could not write '" + name + "': " + files.failureReason(e));
        }
    }

    // 계정 연결을 기다리는 안내는 사람에게 그대로 보이는 글이다 — 모델용 덧말을 붙이지 않는다.
    private static String unwritten(String code, String message) {
        return ToolResponse.USER_ACTION_REQUIRED.equals(code) ? message : message + " Nothing was written.";
    }

    /** 쓸 바이트, 또는 아무것도 쓰지 않고 돌려줄 ToolResponse 오류 — 둘 중 하나만 있다. */
    private record Built(byte[] bytes, String error) {
        static Built of(byte[] bytes) {
            return new Built(bytes, null);
        }

        static Built refused(String error) {
            return new Built(null, error);
        }
    }

    // 사람이 같은 파일을 손으로 고치고 있을 수 있다 — 서 있는 것을 읽고 쓰는 일을 한 번에 한다.
    private String whiteboard(WriteFileArgs args, String name, boolean fromTemplate) throws IOException {
        byte[] template = null;
        if (fromTemplate) {
            Optional<Path> source = files.resolve(userId, sessionId, args.template());
            if (source.isEmpty()) {
                return ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                        "template '" + args.template() + "' is not in the workspace — take the name from ls.");
            }
            if (!WHITEBOARD.equals(WorkspaceFileKinds.extensionOf(args.template()))) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "A whiteboard is changed from an .excalidraw template only.");
            }
            template = files.readWhole(source.get());
        } else if (files.resolve(userId, sessionId, Workspace.OUTPUT_DIR + "/" + name).isEmpty()
                && files.resolve(userId, sessionId, name).isPresent()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'" + name + "' is a file the user attached and stays as it is — "
                    + "to change it, give it as template too; the changed one is written under outputs/.");
        }
        byte[] from = template;
        boolean itself = from != null && files.resolve(userId, sessionId, args.template())
                .equals(files.resolve(userId, sessionId, Workspace.OUTPUT_DIR + "/" + name));
        AtomicReference<WorkspaceWhiteboard.Result> drawn = new AtomicReference<>();
        Workspace.Entry e = files.rewrite(userId, sessionId, name, standing -> {
            if (from != null && standing != null && !itself) {
                throw new IllegalArgumentException("'" + name + "' already stands under outputs/ and may hold what the user drew — "
                        + "leave template out to change it, or take another name.");
            }
            drawn.set(WorkspaceWhiteboard.apply(standing != null ? standing : from, args.shapes()));
            return drawn.get().bytes();
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", e.name());
        result.put("sizeBytes", e.sizeBytes());
        result.put("added", drawn.get().added());
        result.put("changed", drawn.get().changed());
        result.put("removed", drawn.get().removed());
        result.put("note", "Attached under your answer when this turn ends; a whiteboard open in the user's Canvas takes the change in then. "
                + "Look at it with LookAtCanvas.");
        return ToolResponse.success(result);
    }

    private Built fromTemplate(WorkflowControl control, WriteFileArgs args, String ext, Map<String, Object> result)
            throws IOException {
        Optional<Path> source = files.resolve(userId, sessionId, args.template());
        if (source.isEmpty()) {
            return Built.refused(ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                    "template '" + args.template() + "' is not in the workspace — take the name from ls."));
        }
        if (!ext.equals(WorkspaceFileKinds.extensionOf(args.template()))) {
            return Built.refused(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "The output keeps the template's format — give name a ."
                    + WorkspaceFileKinds.extensionOf(args.template()) + " extension."));
        }
        byte[] template = files.readWhole(source.get());
        WorkspaceTemplateFiller.Result filled = switch (ext) {
            case "xlsx" -> WorkspaceTemplateFiller.fillWorkbook(template, args.insert(), args.cells(), args.placements(),
                    data != null && data.placements() ? new ResultTableReader(data.gate(), data.pageTool(), control.workflowId(), data.maxRows()) : null);
            case "docx" -> WorkspaceTemplateFiller.fillDocx(template, args.replacements(), args.tableEdits());
            case "hwpx" -> WorkspaceTemplateFiller.fillHwpx(template, args.replacements(), args.tableEdits());
            case "pdf" -> WorkspaceTemplateFiller.fillPdf(template, args.fields(), args.tableEdits());
            default -> WorkspaceTemplateFiller.fillPptx(template, args.replacements(), args.tableEdits());
        };
        result.putAll(filled.report());
        return Built.of(filled.bytes());
    }

    private static Built officeBytes(WriteFileArgs args, String ext, Map<String, Object> result) throws IOException {
        return switch (ext) {
            case "xlsx" -> {
                if (args.sheets() == null || args.sheets().isEmpty()) {
                    yield Built.refused(ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "An .xlsx file needs sheets."));
                }
                List<WorkspaceXlsxWriter.SheetData> sheets = args.sheets().stream()
                        .map(s -> new WorkspaceXlsxWriter.SheetData(s.name(), s.columns(), s.rows(), s.numberColumns()))
                        .toList();
                byte[] written = WorkspaceXlsxWriter.write(sheets);
                if (args.cells() == null || args.cells().isEmpty()) {
                    yield Built.of(written);
                }
                WorkspaceTemplateFiller.Result filled = WorkspaceTemplateFiller.fillWorkbook(written, args.cells());
                result.putAll(filled.report());
                yield Built.of(filled.bytes());
            }
            case "docx" -> Built.of(WorkspaceDocxWriter.write(args.blocks()));
            default -> Built.of(WorkspacePptxWriter.write(args.slides()));
        };
    }

    // 셸이 쓴 페이지에 끼운다 — 이미 끼운 endpoint 는 제자리에서 새 값으로, 새 것은 맨 뒤에, 넘기지 않은 것은 그대로다.
    private Built endpointsInto(WorkflowControl control, WriteFileArgs args, String name, Set<String> endpointIds,
                               Map<String, Object> result) throws IOException {
        if (endpointIds.isEmpty()) {
            return Built.refused(ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "An .html takes endpoints — write the page itself with Bash, then put Data Endpoint rows into it here."));
        }
        Optional<Path> file = files.resolveOutput(userId, sessionId, name);
        if (file.isEmpty()) {
            return Built.refused(ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                    "'" + name + "' is not under outputs/ — write the page with Bash first."));
        }
        String html = new String(files.readWhole(file.get()), StandardCharsets.UTF_8);
        Set<String> all = new LinkedHashSet<>(WorkspaceHtmlData.endpointIdsOf(html));
        all.addAll(endpointIds);
        if (all.size() > MAX_ENDPOINTS) {
            return Built.refused(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "At most " + MAX_ENDPOINTS
                    + " endpoints per file — '" + name + "' would carry " + all.size() + "."));
        }
        // endpoint 하나라도 돌지 않으면 쓰지 않는다 — 빈 데이터로 그려진 화면이 "데이터가 없다" 로 읽힌다.
        Map<String, Object> embedded = new LinkedHashMap<>();
        Map<String, Object> summary = new LinkedHashMap<>();
        DataEndpointRows source = new DataEndpointRows(data.gate(), control.workflowId(), data.endpointTool(), data.listTool());
        source.refuseWriters(endpointIds);
        for (String id : endpointIds) {
            ObjectNode snapshot = source.snapshot(id, args.limit());
            embedded.put(id, snapshot);
            summary.put(id, Map.of("rowCount", snapshot.path("rowCount").asInt(),
                    "truncated", snapshot.path("truncated").asBoolean()));
        }
        result.put("endpoints", summary);
        String merged = WorkspaceHtmlData.merge(html, embedded);
        // 파일은 이미 쓰였다 — 브라우저가 멈출 자리만 알려 준다. 없으면 키를 싣지 않는다("검사했고 깨끗하다" 는 말하지 않는다).
        List<WorkspaceJsSyntax.Problem> problems = WorkspaceJsSyntax.check("html", merged);
        if (!problems.isEmpty()) {
            result.put("syntaxErrors", WorkspaceJsSyntax.toMaps(problems));
        }
        return Built.of(merged.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isHtml(String ext) {
        return "html".equals(ext) || "htm".equals(ext);
    }

    private String unsupported(String name) {
        return "'" + name + "' — WriteFile writes .xlsx, .docx and .pptx, changes an .hwpx and fills a .pdf form given as template"
                + (data != null && data.endpoints() ? ", and puts Data Endpoint rows into an .html" : "")
                + "; write a text file (csv, json, md, html, js …) with Bash.";
    }

    /** 무엇을 만들기 전에 가리는 인자 오류 — 있으면 오류 응답, 없으면 null. */
    private String refusal(WriteFileArgs args, String name, String ext, boolean fromTemplate, Set<String> endpointIds) {
        boolean placementsGiven = args.placements() != null && !args.placements().isEmpty();
        if (placementsGiven && (data == null || !data.placements())) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "placements is not available here — there is no result table to read; write the values with cells.");
        }
        if (!endpointIds.isEmpty() && (data == null || !data.endpoints())) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "endpoints is not available here — there is no Data Endpoint to embed.");
        }
        boolean html = isHtml(ext);
        if (!endpointIds.isEmpty() && !html) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "endpoints works with .html files only.");
        }
        if (WHITEBOARD.equals(ext) && (args.shapes() == null || args.shapes().isEmpty())) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "An .excalidraw file takes shapes.");
        }
        if (!fromTemplate && !OFFICE.contains(ext) && !WHITEBOARD.equals(ext) && !(html && data != null && data.endpoints())) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, unsupported(name));
        }
        String wrong = wrongGroups(args, ext, fromTemplate);
        if (wrong != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, wrong);
        }
        if (endpointIds.size() > MAX_ENDPOINTS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "At most " + MAX_ENDPOINTS + " endpoints per file.");
        }
        return null;
    }

    /**
     * 확장자(와 template 여부)가 받지 않는 인자 묶음이 있으면 그 안내, 없으면 null. 묶음이 여럿이라 모델이 섞어 쓰기 쉬워서
     * schema 의 if/then 에 기대지 않고 여기서 가린다.
     */
    private static String wrongGroups(WriteFileArgs a, String ext, boolean fromTemplate) {
        if (fromTemplate && !TEMPLATES.contains(ext)) {
            return "template works with .xlsx, .docx, .pptx, .hwpx, .pdf and .excalidraw only."
                    + ("hwp".equals(ext) ? " Convert the .hwp first with hwp2hwpx <file.hwp> outputs/<file.hwpx> in Bash, then give that as template; where that command "
                            + "is not found, tell the user the document has to be saved as .hwpx." : "");
        }
        List<String> allowed = WHITEBOARD.equals(ext) ? List.of("shapes") : fromTemplate
                ? ("xlsx".equals(ext) ? List.of("insert", "cells", "placements")
                        : "pdf".equals(ext) ? List.of("fields", "tableEdits") : List.of("replacements", "tableEdits"))
                : switch (ext) {
                    case "xlsx" -> List.of("sheets", "cells");
                    case "docx" -> List.of("blocks");
                    case "pptx" -> List.of("slides");
                    default -> List.of("endpoints");
                };
        List<String> given = new ArrayList<>();
        if (a.sheets() != null) given.add("sheets");
        if (a.blocks() != null) given.add("blocks");
        if (a.slides() != null) given.add("slides");
        if (a.cells() != null) given.add("cells");
        if (a.replacements() != null) given.add("replacements");
        if (a.placements() != null) given.add("placements");
        if (a.insert() != null) given.add("insert");
        if (a.tableEdits() != null) given.add("tableEdits");
        if (a.fields() != null) given.add("fields");
        if (a.shapes() != null) given.add("shapes");
        given.removeAll(allowed);
        if (given.isEmpty()) {
            return null;
        }
        return (fromTemplate ? "A ." + ext + " written from a template" : "A ." + ext + " file")
                + " takes " + String.join(" and ", allowed) + " — not " + String.join(", ", given) + ".";
    }
}
