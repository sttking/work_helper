package com.daquv.quvi.agent.common.tool.workspace;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.service.workspace.CsvRows;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.service.workspace.WorkspaceDocxWriter;
import com.daquv.quvi.service.workspace.WorkspaceFileKinds;
import com.daquv.quvi.service.workspace.WorkspaceHtmlData;
import com.daquv.quvi.service.workspace.WorkspaceJsSyntax;
import com.daquv.quvi.service.workspace.WorkspacePptxWriter;
import com.daquv.quvi.service.workspace.WorkspaceResultTable;
import com.daquv.quvi.service.workspace.WorkspaceTemplateFiller;
import com.daquv.quvi.service.workspace.WorkspaceXlsxWriter;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;

import com.daquv.quvi.util.FormulaGuard;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * WriteFile — 셸(Bash)이 만들지 못하는 파일을 작업 공간의 {@code outputs/} 에 쓴다. turn 이 끝나면 그 turn 에 만든 파일이 답
 * 아래 내려받기 칩으로 붙는다(이 핸들러가 아니라 turn 의 전후 비교가 칩을 정한다).
 *
 * <p>형식은 확장자가 정한다 — xlsx·docx·pptx 는 고정 모듈이 표·블록·슬라이드에서 쓴다(agent 가 바이너리를 만들지 않는다).
 * {@code template} 을 주면 올린 양식을 복사해 값만 채운다. {@code .html} 은 셸로 쓴 쪽에 Data Endpoint 의 행을 끼운다. 글 파일은
 * 셸이 쓴다 — 여기서는 거절한다. 확장자에 맞지 않는 인자 묶음은 거절하고 그 확장자가 받는 묶음을 알려 준다. agent 의 것
 * ({@link #xlsxOnly})은 xlsx 만 만든다.
 */
@Slf4j
public class WriteFileHandler<S extends WorkspaceToolState> extends AbstractToolHandler<S, WriteFileArgs> {

    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final Set<String> OFFICE = Set.of("xlsx", "docx", "pptx");

    static final int MAX_ENDPOINTS = 10;

    private final SessionWorkspaceService workspace;
    /** null 이면 이 대화에는 Data Endpoint 가 없다 — {@code endpoints} 를 거절한다. */
    private final WorkspaceHtmlData.EndpointSource endpointSource;
    /** null 이면 이 대화에는 AskData 답이 없다 — {@code placements} 를 거절한다. */
    private final WorkspaceResultTable.Source resultSource;
    private final boolean documents;

    public WriteFileHandler(SessionWorkspaceService workspace) {
        this(workspace, null);
    }

    public WriteFileHandler(SessionWorkspaceService workspace, WorkspaceHtmlData.EndpointSource endpointSource) {
        this(workspace, endpointSource, null);
    }

    public WriteFileHandler(SessionWorkspaceService workspace, WorkspaceHtmlData.EndpointSource endpointSource,
                            WorkspaceResultTable.Source resultSource) {
        this(workspace, endpointSource, resultSource, true);
    }

    private WriteFileHandler(SessionWorkspaceService workspace, WorkspaceHtmlData.EndpointSource endpointSource,
                             WorkspaceResultTable.Source resultSource, boolean documents) {
        super(WriteFileArgs.class);
        this.workspace = workspace;
        this.endpointSource = endpointSource;
        this.resultSource = resultSource;
        this.documents = documents;
    }

    // agent 는 Orchestrator 와 같은 seed tool 을 받지만 만드는 형식은 xlsx 뿐이다 — 문서 형식과 Data Endpoint 는 Orchestrator 에만 있다.
    public static <S extends WorkspaceToolState> WriteFileHandler<S> xlsxOnly(SessionWorkspaceService workspace) {
        return new WriteFileHandler<>(workspace, null, null, false);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.WRITE_FILE.matches(toolName);
    }

    @Override
    protected String handle(S state, String toolName, WriteFileArgs args) {
        if (!workspace.isActive()) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "The file workspace is off in this deployment.");
        }
        if (state.getSessionId() == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "This conversation has no session yet — files cannot be kept.");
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
            Map<String, Object> data = new LinkedHashMap<>();
            Built built;
            if (fromTemplate) {
                built = fromTemplate(state, args, ext, data);
            } else if (OFFICE.contains(ext)) {
                built = officeBytes(args, ext);
            } else if ("html".equals(ext) || "htm".equals(ext)) {
                built = endpointsInto(state, args, name, endpointIds, data);
            } else {
                built = Built.refused(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, unsupported(name)));
            }
            if (built.error() != null) {
                return built.error();
            }
            SessionWorkspaceService.Entry e = workspace.write(state.getUserId(), state.getSessionId(), name, built.bytes());
            data.put("name", e.name());
            data.put("sizeBytes", e.sizeBytes());
            // 양식의 보고가 단 note(덜 읽은 placement, 양식에 없는 글)를 덮지 않는다 — agent 가 사람에게 알릴 말이다.
            data.merge("note", "Attached under your answer as a download when this turn ends.",
                    (filled, attached) -> filled + " " + attached);
            return ToolResponse.success(data);
        } catch (WorkspaceResultTable.Unreadable e) {
            return ToolResponse.error(e.code(), e.getMessage() + " Nothing was written.");
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        } catch (IOException | UncheckedIOException e) {
            log.warn("WriteFile '{}' failed: {}", name, e.toString());
            return ToolResponse.error(ToolResponse.FILE_WRITE_ERROR, "Could not write '" + name + "': " + workspace.failureReason(e));
        }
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

    /** 무엇을 만들기 전에 가리는 인자 오류 — 있으면 ToolResponse 오류, 없으면 null. */
    private String refusal(WriteFileArgs args, String name, String ext, boolean fromTemplate, Set<String> endpointIds) {
        if (!documents && fromTemplate) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "template is not available here — write a new .xlsx with sheets.");
        }
        if (!documents && !"xlsx".equals(ext)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, unsupported(name));
        }
        String wrong = wrongGroups(args, ext, fromTemplate);
        if (wrong != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, wrong);
        }
        if (args.placements() != null && !args.placements().isEmpty() && resultSource == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "placements is not available in this conversation — there is no AskData answer to read; write the values with cells.");
        }
        if (endpointIds.isEmpty()) {
            return null;
        }
        if (!"html".equals(ext) && !"htm".equals(ext)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "endpoints works with .html files only.");
        }
        if (endpointSource == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "endpoints is not available in this conversation — there is no Data Endpoint to embed.");
        }
        if (endpointIds.size() > MAX_ENDPOINTS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "At most " + MAX_ENDPOINTS + " endpoints per file.");
        }
        return null;
    }

    private Built fromTemplate(S state, WriteFileArgs args, String ext, Map<String, Object> data) throws IOException {
        Optional<Path> source = workspace.resolve(state.getUserId(), state.getSessionId(), args.template());
        if (source.isEmpty()) {
            return Built.refused(ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                    "template '" + args.template() + "' is not in the workspace — take the name from ls."));
        }
        if (!ext.equals(WorkspaceFileKinds.extensionOf(args.template()))) {
            return Built.refused(ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "The output keeps the template's format — give name a ." + WorkspaceFileKinds.extensionOf(args.template()) + " extension."));
        }
        byte[] template = Files.readAllBytes(source.get());
        WorkspaceTemplateFiller.Result filled = switch (ext) {
            case "xlsx" -> WorkspaceTemplateFiller.fillWorkbook(template, args.cells(), args.placements(), resultSource);
            case "docx" -> WorkspaceTemplateFiller.fillDocx(template, args.replacements());
            default -> WorkspaceTemplateFiller.fillPptx(template, args.replacements());
        };
        data.putAll(filled.report());
        return Built.of(filled.bytes());
    }

    private static Built officeBytes(WriteFileArgs args, String ext) throws IOException {
        return switch (ext) {
            case "xlsx" -> {
                if (args.sheets() == null || args.sheets().isEmpty()) {
                    yield Built.refused(ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                            "An .xlsx file needs sheets."));
                }
                List<WorkspaceXlsxWriter.SheetData> sheets = args.sheets().stream()
                        .map(s -> new WorkspaceXlsxWriter.SheetData(s.name(), s.columns(), s.rows(), s.numberColumns()))
                        .toList();
                yield Built.of(WorkspaceXlsxWriter.write(sheets));
            }
            case "docx" -> Built.of(WorkspaceDocxWriter.write(args.blocks()));
            default -> Built.of(WorkspacePptxWriter.write(args.slides()));
        };
    }

    // 셸이 쓴 페이지에 끼운다 — 이미 끼운 endpoint 는 제자리에서 새 값으로, 새 것은 맨 뒤에, 넘기지 않은 것은 그대로다.
    private Built endpointsInto(S state, WriteFileArgs args, String name, Set<String> endpointIds,
                                Map<String, Object> data) throws IOException {
        if (endpointIds.isEmpty()) {
            return Built.refused(ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "An .html takes endpoints — write the page itself with Bash, then put Data Endpoint rows into it here."));
        }
        Optional<Path> file = workspace.resolveOutput(state.getUserId(), state.getSessionId(), name);
        if (file.isEmpty()) {
            return Built.refused(ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                    "'" + name + "' is not under outputs/ — write the page with Bash first."));
        }
        String html = new String(Files.readAllBytes(file.get()), StandardCharsets.UTF_8);
        Set<String> all = new LinkedHashSet<>(WorkspaceHtmlData.endpointIdsOf(html));
        all.addAll(endpointIds);
        if (all.size() > MAX_ENDPOINTS) {
            return Built.refused(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "At most " + MAX_ENDPOINTS
                    + " endpoints per file — '" + name + "' would carry " + all.size() + "."));
        }
        Map<String, Object> embedded = new LinkedHashMap<>();
        String failed = embedEndpoints(endpointSource, state, endpointIds, args.limit(), "the file was not changed",
                embedded, data);
        if (failed != null) {
            return Built.refused(failed);
        }
        String merged = WorkspaceHtmlData.merge(html, embedded);
        syntaxErrorsOf("html", merged, data);
        return Built.of(merged.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 각 endpoint 의 snapshot 을 {@code embedded} 에, 행 수 요약을 {@code data} 에 담는다. 하나라도 실패하면 그 오류를 돌려주고,
     * 호출자는 파일을 건드리지 않아야 한다. {@code untouched} 는 그 오류 문구에 붙는 "파일이 어떻게 남았는지" 다.
     */
    static String embedEndpoints(WorkspaceHtmlData.EndpointSource source, WorkspaceToolState state, Set<String> endpointIds,
                                 Integer limit, String untouched, Map<String, Object> embedded, Map<String, Object> data) {
        Map<String, Object> summary = new LinkedHashMap<>();
        for (String id : endpointIds) {
            ObjectNode snapshot;
            try {
                snapshot = snapshotUnderAttributes(source, state, id, limit);
            } catch (RuntimeException e) {
                // endpoint 하나라도 돌지 않으면 쓰지 않는다 — 빈 데이터로 그려진 화면이 "데이터가 없다" 로 읽힌다.
                return ToolResponse.error(ToolResponse.ENDPOINT_FAILED,
                        "Data Endpoint '" + id + "' did not run, so " + untouched + ": " + e.getMessage());
            }
            embedded.put(id, snapshot);
            summary.put(id, Map.of("rowCount", snapshot.path("rowCount").asInt(),
                    "truncated", snapshot.path("truncated").asBoolean()));
        }
        data.put("endpoints", summary);
        return null;
    }

    private String unsupported(String name) {
        return "'" + name + "' — WriteFile writes " + (documents ? ".xlsx, .docx and .pptx, and puts Data Endpoint rows into an .html" : ".xlsx")
                + "; write a text file (csv, json, md, html, js …) with Bash.";
    }

    /**
     * 확장자(와 template 여부)가 받지 않는 인자 묶음이 있으면 그 안내, 없으면 null. 묶음이 일곱이라 모델이 섞어 쓰기 쉬워서
     * schema 의 if/then 에 기대지 않고 여기서 가린다.
     */
    private static String wrongGroups(WriteFileArgs a, String ext, boolean fromTemplate) {
        if (fromTemplate && !OFFICE.contains(ext)) {
            return "template works with .xlsx, .docx and .pptx only.";
        }
        List<String> allowed = fromTemplate
                ? ("xlsx".equals(ext) ? List.of("cells", "placements") : List.of("replacements"))
                : List.of(switch (ext) {
                    case "xlsx" -> "sheets";
                    case "docx" -> "blocks";
                    case "pptx" -> "slides";
                    default -> "endpoints";
                });
        List<String> given = new ArrayList<>();
        if (a.sheets() != null) given.add("sheets");
        if (a.blocks() != null) given.add("blocks");
        if (a.slides() != null) given.add("slides");
        if (a.cells() != null) given.add("cells");
        if (a.replacements() != null) given.add("replacements");
        if (a.placements() != null) given.add("placements");
        given.removeAll(allowed);
        if (given.isEmpty()) {
            return null;
        }
        return (fromTemplate ? "A ." + ext + " written from a template" : "A ." + ext + " file")
                + " takes " + String.join(" and ", allowed) + " — not " + String.join(", ", given) + ".";
    }

    /** 파일은 이미 쓰였다 — 브라우저가 멈출 자리만 알려 준다. 없으면 키를 싣지 않는다("검사했고 깨끗하다" 는 말하지 않는다). */
    static void syntaxErrorsOf(String ext, String text, Map<String, Object> data) {
        List<WorkspaceJsSyntax.Problem> problems = WorkspaceJsSyntax.check(ext, text);
        if (!problems.isEmpty()) {
            data.put("syntaxErrors", WorkspaceJsSyntax.toMaps(problems));
        }
    }

    // agent 스레드에는 요청 스코프가 없어 권한 속성은 state 에만 산다. 안 세우면 Access Rule 이 속성 없이 판정해 CallDataEndpoint 와
    // 다른 행이 끼거나 막힌다. state 가 비었으면 그 스레드에 선 값을 그대로 둔다.
    static ObjectNode snapshotUnderAttributes(WorkspaceHtmlData.EndpointSource source, WorkspaceToolState state,
                                              String endpointId, Integer limit) {
        RequestAttributes carried = state.agentContext().getRequestAttributes();
        if (carried == null || carried.isEmpty()) {
            return source.snapshot(state.getUserId(), endpointId, limit, state.agentContext().getWorkflowId());
        }
        return RequestAttributeContext.supplyWith(carried,
                () -> source.snapshot(state.getUserId(), endpointId, limit, state.agentContext().getWorkflowId()));
    }

    /**
     * csv·tsv 는 BOM 을 앞에 둔다 — 없으면 Windows Excel 이 로컬 인코딩으로 읽어 한글이 깨진다.
     * 수식으로 읽히는 칸({@link FormulaGuard})은 앞에 {@code '} 를 붙인다 — agent 가 DB 결과에서 옮긴 글자가 칸에 있을 수 있다.
     */
    public static byte[] textBytes(String ext, String content) {
        if (!("csv".equals(ext) || "tsv".equals(ext))) {
            return content.getBytes(StandardCharsets.UTF_8);
        }
        String cells = content.startsWith("\uFEFF") ? content.substring(1) : content;
        byte[] body = formulaGuarded(cells, "tsv".equals(ext) ? '\t' : ',').getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[UTF8_BOM.length + body.length];
        System.arraycopy(UTF8_BOM, 0, out, 0, UTF8_BOM.length);
        System.arraycopy(body, 0, out, UTF8_BOM.length, body.length);
        return out;
    }

    // 칸이 하나도 걸리지 않으면 agent 가 쓴 글자를 그대로 둔다 — 줄바꿈·인용을 다시 쓰지 않는다.
    private static String formulaGuarded(String content, char delimiter) {
        List<List<String>> rows = new ArrayList<>();
        boolean guarded = false;
        try (CsvRows csv = new CsvRows(new StringReader(content), delimiter)) {
            for (List<String> row = csv.next(); row != null; row = csv.next()) {
                rows.add(row);
                guarded |= row.stream().anyMatch(FormulaGuard::startsLikeFormula);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (!guarded) {
            return content;
        }
        StringBuilder out = new StringBuilder(content.length() + 16);
        for (List<String> row : rows) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) out.append(delimiter);
                out.append(quoted(FormulaGuard.guarded(row.get(i)), delimiter));
            }
            out.append("\r\n");
        }
        return out.toString();
    }

    private static String quoted(String cell, char delimiter) {
        boolean needs = cell.indexOf(delimiter) >= 0 || cell.indexOf('"') >= 0
                || cell.indexOf('\n') >= 0 || cell.indexOf('\r') >= 0;
        return needs ? '"' + cell.replace("\"", "\"\"") + '"' : cell;
    }
}
