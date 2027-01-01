package com.daquv.quvi.service.eval.casefile;

import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse.ParsedRowResult;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse;
import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RejectedRowsException;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.casefile.EvalCaseSheetFormat.FormOptions;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Eval Case 파일 반입·반출 — xlsx/xls/csv/json 이 같은 열(필드) 이름 집합을 쓴다.
 *
 * <p>why JSON: 고객사 문서보안(DRM)이 Office 문서만 걸고 평문 텍스트는 통과시키는 경우가 많아, 엑셀이 원천적으로 막힌
 * 현장의 유일한 대량 등록 경로가 된다.
 */
@Service
@RequiredArgsConstructor
public class EvalCaseFileService {

    private static final String XLSX_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String CSV_TYPE = "text/csv; charset=UTF-8";
    private static final String JSON_TYPE = "application/json; charset=UTF-8";
    private static final long MAX_RANGE = 100_000;

    private final EvalCrudService evalCrudService;

    /** @param skipped 시트가 나를 수 없어 파일에서 뺀 케이스 수 — 0 이 아니면 부르는 쪽이 그 사실을 알려야 한다 */
    public record ExportedFile(byte[] bytes, String contentType, String filename, int skipped) {}

    /**
     * 파일을 읽어 {@link EvalCrudService#importEvalCases} 로 등록한다. 파일 오류는 저장 전에 모아 한꺼번에 거절하고,
     * 응답과 거절 행의 {@code index} 는 보낸 케이스 순번이 아니라 <b>파일의 행 번호</b>다(JSON 은 배열 순번).
     *
     * @throws RejectedRowsException 행 검증 실패, 또는 등록 단계의 행별 거절
     * @throws BusinessException 파일을 읽을 수 없음 · 등록할 케이스가 없음
     */
    public AddEvalCasesResponse importFile(String filename, byte[] bytes, Long universeId, Long versionId,
            FormOptions form, Boolean overwriteExisting) {
        Parsed parsed = parseWhole(filename, bytes, form);

        // 오류 행이 없으니 rows 와 cases 는 같은 순서·같은 길이다 — 등록 단계는 보낸 순번(1..n)으로 행을 가리킨다.
        List<Integer> sourceRows = parsed.rows.stream().map(ParsedRowResult::getIndex).toList();
        AddEvalCasesResponse response;
        try {
            response = evalCrudService.importEvalCases(new AddEvalCasesRequest(universeId, versionId, parsed.cases),
                    Boolean.TRUE.equals(overwriteExisting));
        } catch (RejectedRowsException e) {
            List<ParsedRowResult> reasons = e.getData() instanceof AddEvalCasesResponse r && r.getDetails() != null
                    ? r.getDetails().stream().filter(d -> d.getErrorMessage() != null && !d.getErrorMessage().isBlank())
                            .map(d -> atSourceRow(sourceRows, d)).toList()
                    : List.of();
            if (reasons.isEmpty()) throw e;
            throw new RejectedRowsException(e.getExceptionMessage(), e.getMessage(), rejected(reasons));
        }
        if (response.getDetails() != null) {
            response.setDetails(response.getDetails().stream().map(d -> atSourceRow(sourceRows, d)).toList());
        }
        return response;
    }

    /**
     * 반입이 파일의 한 행을 어떻게 할지. {@code sameQuestion} 은 같은 질문인 그 version 의 케이스 번호(display_no)로, 비었으면 새
     * 케이스다. {@code repeated} 는 파일의 앞 행과 같은 질문이라 등록이 거절한다.
     */
    public record PlannedRow(int row, String question, List<Integer> sameQuestion, boolean repeated) {}

    /**
     * {@link #importFile} 이 저장 전에 하는 읽기 그대로 파일을 읽고, 각 행을 그 version 의 질문과 견준다 — 아무것도 쓰지 않는다. 파일
     * 오류는 {@link #importFile} 과 같은 예외로 던진다. Gold SQL·Eval Profile 같은 행의 검증은 등록 단계의 것이라 여기서 보지 않는다.
     */
    public List<PlannedRow> plan(String filename, byte[] bytes, Long universeId, Long versionId, FormOptions form) {
        Parsed parsed = parseWhole(filename, bytes, form);
        List<EvalCaseListResponse> all = evalCrudService.getEvalCases(universeId, versionId);
        List<EvalCaseItem> items = all.isEmpty() || all.get(0).getTests() == null ? List.of() : all.get(0).getTests();
        // 등록의 중복 판정과 같은 열쇠 — 앞뒤 공백만 걷은 질문(EvalCrudService#canonicalQuestion).
        Map<String, List<Integer>> existing = new LinkedHashMap<>();
        for (EvalCaseItem i : items) {
            if (i.getInputQuestion() != null) {
                existing.computeIfAbsent(i.getInputQuestion().trim(), q -> new ArrayList<>()).add(i.getDisplayNo());
            }
        }
        Set<String> seen = new HashSet<>();
        List<PlannedRow> planned = new ArrayList<>();
        for (ParsedRowResult r : parsed.rows) {
            String question = r.getInputQuestion() == null ? "" : r.getInputQuestion().trim();
            planned.add(new PlannedRow(r.getIndex(), r.getInputQuestion(),
                    existing.getOrDefault(question, List.of()), !seen.add(question)));
        }
        return planned;
    }

    /** 파일 전체를 읽는다 — 한 행이라도 틀리면 어느 행도 등록하지 않으므로 행별 거절을 모아 던진다. */
    private static Parsed parseWhole(String filename, byte[] bytes, FormOptions form) {
        boolean json = filename != null && filename.toLowerCase(Locale.ROOT).endsWith(".json");
        Parsed parsed = json ? parseJson(bytes, form) : parseSheet(filename, bytes, form);

        if (parsed.errors > 0) {
            throw new RejectedRowsException(ExceptionMessage.EVAL_CASE_FILE_INVALID,
                    "파일에 오류가 " + parsed.errors + "개 있어 Eval Case 를 하나도 등록하지 않았습니다. 고친 뒤 다시 올려 주세요.",
                    rejected(parsed.rows.stream().filter(r -> r.getErrorMessage() != null).toList()));
        }
        if (parsed.cases.isEmpty()) {
            throw new BusinessException(ExceptionMessage.NO_VALID_EVAL_CASE,
                    "파일에서 등록할 수 있는 Eval Case 를 찾지 못했습니다. 질문이 채워진 행이 있는지 확인하세요.");
        }
        return parsed;
    }

    /**
     * 그 version 의 Eval Case 를 같은 포맷의 파일로. 열 이름·값 형식은 {@link EvalCaseSheetFormat} 이 반입과 함께
     * 정하므로 세 포맷 모두 받은 파일을 그대로 다시 올리면 멀티턴·케이스별 평가 옵션까지 복원된다.
     *
     * @param evalCaseIds 내보낼 케이스 id. null 이면 전부, 비어 있으면 0건이다 — 검색 거르기는 부르는 쪽이 id 로 풀어 넘긴다
     * @param format {@code xlsx} · {@code csv} · {@code json}
     */
    public ExportedFile export(Long universeId, Long versionId, Set<Integer> evalCaseIds, String format)
            throws IOException {
        List<EvalCaseListResponse> all = evalCrudService.getEvalCases(universeId, versionId);
        List<EvalCaseItem> items = all.isEmpty() || all.get(0).getTests() == null ? List.of() : all.get(0).getTests();
        if (evalCaseIds != null) {
            items = items.stream().filter(i -> i.getId() != null && evalCaseIds.contains(i.getId())).toList();
        }
        // 시트는 turn-0 기대 종류를 나르지 못한다(TI-I40) — turn-0 에 되묻기를 선언한 케이스는 gold 가 없으면 반입이 거절하고,
        // gold 가 있으면 SQL 케이스로 읽혀 다른 케이스가 된다(TI-I36). 이유 없이 저장된 옛 대체 Gold 는 다른 Version 에 새로
        // 등록될 때 이유를 요구받아 그 행이 거절된다(SE-I80). 빼고 몇 건인지 알린다.
        List<EvalCaseItem> expressible = items.stream().filter(EvalCaseFileService::expressibleInSheet).toList();
        int skipped = items.size() - expressible.size();
        items = expressible;
        List<String> headers = EvalCaseSheetFormat.buildHeader(items);
        List<List<String>> rows = new ArrayList<>();
        for (EvalCaseItem i : items) {
            rows.add(EvalCaseSheetFormat.buildRow(headers, i));
        }
        // 실행결과 다운로드와 같은 규칙 — 날짜를 이름에 넣어 여러 번 받아도 (1),(2) 로 뭉개지지 않게.
        String stem = "eval-cases-" + LocalDate.now();
        return switch (format == null ? "xlsx" : format.toLowerCase(Locale.ROOT)) {
            case "json" -> new ExportedFile(writeJson(headers, rows), JSON_TYPE, stem + ".json", skipped);
            case "csv" -> new ExportedFile(EvalCaseSheets.writeCsv(headers, rows), CSV_TYPE, stem + ".csv", skipped);
            case "xlsx" -> new ExportedFile(EvalCaseSheets.writeXlsx("eval-cases", headers, rows), XLSX_TYPE,
                    stem + ".xlsx", skipped);
            default -> throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "지원하지 않는 내보내기 형식입니다: " + format + " (xlsx, csv, json)");
        };
    }

    // gold 유무로 가르지 않는다 — 저작은 turn-0 을 되묻기로 바꿔도 gold 를 지우지 않아, gold 를 지닌 되묻기 케이스가 있다.
    private static boolean expressibleInSheet(EvalCaseItem item) {
        return (item.getOutcomeType() == null || item.getOutcomeType() == OutcomeType.PRODUCES_SQL)
                && (item.getAltGoldSqls() == null || item.getAltGoldSqls().stream().allMatch(
                        a -> a == null || a.getSql() == null || a.getSql().isBlank()
                                || (a.getReason() != null && !a.getReason().isBlank())));
    }

    /**
     * {@code "12, 15-20, 30"} — id 와 닫힌 구간의 쉼표 목록. null 은 null(전부), 공백뿐이면 빈 집합(0건)이다.
     * URL 길이를 아끼려 연속 id 를 구간으로 묶어 보내는 호출자를 위한 표기다.
     *
     * @throws BusinessException 읽을 수 없는 토큰, 또는 터무니없이 넓은 구간
     */
    public static Set<Integer> parseEvalCaseIds(String raw) {
        if (raw == null) return null;
        Set<Integer> ids = new HashSet<>();
        for (String token : raw.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) continue;
            try {
                int dash = t.indexOf('-', 1);
                if (dash < 0) {
                    ids.add(Integer.parseInt(t));
                    continue;
                }
                int from = Integer.parseInt(t.substring(0, dash).trim());
                int to = Integer.parseInt(t.substring(dash + 1).trim());
                if (from > to || (long) to - from + 1 > MAX_RANGE) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT, "evalCaseIds 구간이 올바르지 않습니다: " + t);
                }
                // int 루프는 to == Integer.MAX_VALUE 에서 id++ 가 넘쳐 끝나지 않는다
                for (long id = from; id <= to; id++) ids.add((int) id);
            } catch (NumberFormatException e) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "evalCaseIds 를 읽을 수 없습니다: " + t);
            }
        }
        return ids;
    }

    // ── 읽기 ──

    private static final class Parsed {
        final List<ParsedRowResult> rows = new ArrayList<>();
        final List<EvalCaseRequest> cases = new ArrayList<>();
        int errors;

        void ok(int number, EvalCaseRequest tc) {
            cases.add(tc);
            rows.add(new ParsedRowResult(number, tc.getInputQuestion(), null));
        }

        void error(int number, String question, String reason) {
            errors++;
            rows.add(new ParsedRowResult(number, question, reason));
        }
    }

    /** xlsx/xls/csv — 열 이름(헤더 모드) 또는 위치 규약으로 행을 읽는다. */
    private static Parsed parseSheet(String filename, byte[] bytes, FormOptions form) {
        EvalCaseSheets.Table table;
        try {
            table = EvalCaseSheets.read(filename, bytes);
        } catch (IOException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "파일 읽기 실패. 파일을 다시 올려 주세요.");
        }
        final Map<String, Integer> columns;
        try {
            columns = EvalCaseSheetFormat.detectColumns(table.header());
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "첫 줄의 열 이름이 맞지 않습니다: " + e.getMessage());
        }

        Parsed parsed = new Parsed();
        for (EvalCaseSheets.SheetRow row : table.rows()) {
            try {
                EvalCaseRequest tc = columns == null
                        ? EvalCaseSheetFormat.readPositionalRow(row.cells(), form)
                        : EvalCaseSheetFormat.readRow(columns, row.cells(), form);
                if (tc != null) parsed.ok(row.number(), tc);
            } catch (IllegalArgumentException e) {
                String question = columns != null ? EvalCaseSheetFormat.readQuestion(columns, row.cells())
                        : row.cells().isEmpty() ? "" : row.cells().get(0);
                parsed.error(row.number(), question, e.getMessage());
            }
        }
        return parsed;
    }

    /** 케이스 배열 또는 {@code {"evalCases": [...]}}. 원소는 객체이며 필드 이름은 시트 열 이름과 같은 집합이다. */
    private static Parsed parseJson(byte[] bytes, FormOptions form) {
        JsonNode root;
        try {
            root = JsonMappers.DEFAULT.readTree(bytes);
        } catch (JsonProcessingException e) {
            // 파서 원문(내부 클래스·[Source: ...])은 싣지 않는다 — 위치만 사람 말로.
            JsonLocation at = e.getLocation();
            if (at == null) throw invalidJson();
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "JSON 을 읽을 수 없습니다. " + at.getLineNr() + "번째 줄 " + at.getColumnNr() + "번째 글자 근처를 확인하세요.");
        } catch (IOException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "파일 읽기 실패. 파일을 다시 올려 주세요.");
        }
        // "testCases" 는 Agent Test 시절에 반출한 JSON 의 루트 키 — 고객이 쥔 파일이라 계속 읽는다(반출은 evalCases 만 쓴다).
        JsonNode array = root.isArray() ? root : root.path("evalCases").isMissingNode() ? root.path("testCases") : root.path("evalCases");
        if (!array.isArray()) throw invalidJson();

        Parsed parsed = new Parsed();
        for (int i = 0; i < array.size(); i++) {
            JsonNode node = array.get(i);
            if (!node.isObject()) {
                parsed.error(i + 1, "", "객체가 아닙니다.");
                continue;
            }
            Map<String, String> fields = new LinkedHashMap<>();
            node.fields().forEachRemaining(f -> fields.put(f.getKey(), jsonText(f.getValue())));
            try {
                EvalCaseRequest tc = EvalCaseSheetFormat.readJsonCase(fields, form);
                if (tc != null) parsed.ok(i + 1, tc);
            } catch (IllegalArgumentException e) {
                parsed.error(i + 1, jsonQuestion(fields), e.getMessage());
            }
        }
        return parsed;
    }

    private static BusinessException invalidJson() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "JSON 형식이 올바르지 않습니다. Eval Case 배열 또는 {\"evalCases\": [...]} 여야 합니다.");
    }

    /** 셀과 같은 문자열 표기로. 배열은 쉼표로 이어 붙인다 — {@code conditionCols: [1,3]} 이 "1,3" 과 같게. */
    private static String jsonText(JsonNode value) {
        if (value == null || value.isNull()) return "";
        if (value.isArray()) {
            List<String> parts = new ArrayList<>();
            value.forEach(e -> parts.add(e.isNull() ? "" : e.asText().trim()));
            return String.join(",", parts);
        }
        return value.asText().trim();
    }

    private static String jsonQuestion(Map<String, String> fields) {
        for (String name : List.of("inputQuestion", "question")) {
            String v = fields.get(name);
            if (v != null && !v.isBlank()) return v;
        }
        return "";
    }

    private static AddEvalCasesResponse rejected(List<ParsedRowResult> rows) {
        return new AddEvalCasesResponse(false, null, null, null, null, rows, null);
    }

    private static ParsedRowResult atSourceRow(List<Integer> sourceRows, ParsedRowResult sent) {
        int k = sent.getIndex() - 1;
        int row = k >= 0 && k < sourceRows.size() ? sourceRows.get(k) : sent.getIndex();
        return new ParsedRowResult(row, sent.getInputQuestion(), sent.getErrorMessage());
    }

    // ── 쓰기 ──

    /**
     * 시트의 (headers, rows) 를 같은 이름을 쓰는 JSON 배열로. 빈 값인 필드는 싣지 않는다 — JSON 을 고르는 이유가 사람이
     * 열어 고치는 것이라, 안 쓰는 옵션 열이 전 케이스에 빈 문자열로 붙으면 그 목적이 사라진다. 빠진 필드는 반입에서
     * 빈 칸과 같게 읽힌다.
     */
    private static byte[] writeJson(List<String> headers, List<List<String>> rows) throws IOException {
        List<Map<String, String>> cases = new ArrayList<>();
        for (List<String> row : rows) {
            // LinkedHashMap: 열람·수동편집이 목적이라 headers 순서(question 먼저)가 그대로 보여야 한다
            Map<String, String> c = new LinkedHashMap<>();
            for (int i = 0; i < headers.size() && i < row.size(); i++) {
                String value = row.get(i);
                if (value != null && !value.isEmpty()) c.put(headers.get(i), value);
            }
            cases.add(c);
        }
        return JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter().writeValueAsBytes(cases);
    }
}
