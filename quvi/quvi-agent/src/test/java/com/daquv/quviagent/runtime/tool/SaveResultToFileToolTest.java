package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — SaveResultToFile 의 파일은 quvi-data 가 GetResultPage 로 준 행 그대로다(모델을 거치지 않고, 가린 값 그대로). 행은 쪽을
 * 이어 붙이지 않고 한 번에 읽어 한 시점의 것이며, 상한을 넘으면 그 행까지만 저장하며 알린다. 소스가 앞 행만 준 표는 상한 안이라도
 * 전체가 아니라고 알린다. 읽지 못한 표는 어디서 좌표를 가져오는지 알려 주며 거절하고, 조회 목적이 필요하다는 거절은 따로 전한다. CSV
 * 의 글자 칸은 Excel 에서 수식으로 실행되지 않고, 숫자는 지수 표기 없이 DECIMAL 의 scale 까지 자릿수 그대로 쓰인다.
 */
class SaveResultToFileToolTest {

    private static final String USER = "u";
    private static final String SESSION = "s-1";
    private static final String COLS = "\"columns\":[{\"name\":\"region\",\"label\":\"지역\"},{\"name\":\"amt\",\"label\":\"금액\"}]";

    @TempDir
    Path root;

    /** 쪽을 미리 정해 둔 quvi — 부른 인자를 적는다. {@code refusal} 이 있으면 그 errorCode 로 거절한다. */
    static final class StubQuvi implements McpClient {
        final List<Map<String, Object>> calls = new ArrayList<>();
        final List<String> pages;
        final String refusal;

        StubQuvi(List<String> pages, String refusal) {
            this.pages = pages;
            this.refusal = refusal;
        }

        @Override
        public List<McpToolSpec> listTools() {
            return List.of();
        }

        @Override
        public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer answer) {
            calls.add(arguments);
            if (refusal != null) {
                String text = "UNKNOWN".equals(refusal) ? "unknown workflow" : "Choose an inquiry purpose first.";
                throw new McpClientException("tool error: " + text, null, true, text)
                        .withErrorCode("UNKNOWN".equals(refusal) ? null : refusal);
            }
            int at = calls.size() - 1;
            return new McpCallResult.Done(at < pages.size() ? pages.get(at) : "{\"rows\":[]}");
        }
    }

    private SessionWorkspaceService ws() {
        return SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7);
    }

    private SaveResultToFileTool tool(StubQuvi mcp, int maxRows) {
        return new SaveResultToFileTool(new Relay().gate(USER, SESSION, mcp), DataToolShapes.PAGE, ws(), USER, SESSION,
                maxRows);
    }

    private static Map<?, ?> call(SaveResultToFileTool tool, Map<String, Object> args) throws Exception {
        String result = tool.execute(new WorkflowControl("wf-1", e -> { }), "c", SaveResultToFileTool.NAME, args);
        return JsonMappers.DEFAULT.readValue(result, Map.class);
    }

    private String csv(String name) throws Exception {
        return Files.readString(ws().resolveOutput(USER, SESSION, name).orElseThrow(), StandardCharsets.UTF_8);
    }

    private XSSFWorkbook xlsx(String name) throws Exception {
        return new XSSFWorkbook(new ByteArrayInputStream(Files.readAllBytes(ws().resolveOutput(USER, SESSION, name).orElseThrow())));
    }

    @Test
    void theFileHoldsTheMaskedRowsOfOneRead_withHeadersFromTheLabels() throws Exception {
        StubQuvi mcp = new StubQuvi(List.of(
                "{" + COLS + ",\"rows\":[[\"East, North\",10],[\"West\",20],[\"00123\",30]]}",
                "{" + COLS + ",\"rows\":[[\"stitched\",40]]}"), null);

        Map<?, ?> r = call(tool(mcp, 1000), Map.of("workflowId", "w-1", "index", 0, "name", "result.csv"));

        assertThat(r.get("success")).isEqualTo(true);
        // 창 밖 쪽마다 문장이 다시 돌지 않게 — 상한보다 한 행 더를 한 번에 읽는다.
        assertThat(mcp.calls).hasSize(1);
        assertThat(mcp.calls.get(0)).containsEntry("limit", 1001).doesNotContainKeys("offset", "oneRead", "fileFormat");
        assertThat(csv("result.csv")).isEqualTo("﻿지역,금액\r\n\"East, North\",10\r\nWest,20\r\n00123,30\r\n");
    }

    @Test
    void aCsvCellThatWouldRunAsAFormulaIsWrittenAsText_andNumbersKeepTheirDigits() throws Exception {
        StubQuvi mcp = new StubQuvi(List.of(
                "{" + COLS + ",\"rows\":[[\"=HYPERLINK(\\\"http://x\\\")\",12345678.5],[\"@SUM(A1)\",-10],"
                        + "[\"+82-10\",0.00001],[\"-10\",1]]}"), null);

        call(tool(mcp, 1000), Map.of("workflowId", "w-1", "index", 0, "name", "result.csv"));

        assertThat(csv("result.csv")).isEqualTo("﻿지역,금액\r\n\"'=HYPERLINK(\"\"http://x\"\")\",12345678.5\r\n'@SUM(A1),-10\r\n"
                + "'+82-10,0.00001\r\n-10,1\r\n");
    }

    @Test
    void decimalsKeepEveryDigitAndTheirScale_likeTheRowDownloadOfTheSameAnswer() throws Exception {
        String page = "{" + COLS + ",\"rows\":[[\"a\",1234.5678901234567890],[\"b\",123456789012345678.12],"
                + "[\"c\",300.00]]}";

        call(tool(new StubQuvi(List.of(page), null), 1000), Map.of("workflowId", "w-1", "index", 0, "name", "result.csv"));
        call(tool(new StubQuvi(List.of(page), null), 1000), Map.of("workflowId", "w-1", "index", 0, "name", "result.xlsx"));

        assertThat(csv("result.csv")).isEqualTo("﻿지역,금액\r\na,1234.5678901234567890\r\nb,123456789012345678.12\r\nc,300.00\r\n");
        try (XSSFWorkbook wb = xlsx("result.xlsx")) {
            // 정수부가 15자리를 넘는 값은 숫자 셀이면 자릿수가 바뀐다 — 글자 셀로 그대로 둔다.
            assertThat(wb.getSheetAt(0).getRow(2).getCell(1).getStringCellValue()).isEqualTo("123456789012345678.12");
        }
    }

    @Test
    void anXlsxKeepsNumbersAsNumbers_andCodesAsText() throws Exception {
        StubQuvi mcp = new StubQuvi(List.of("{" + COLS + ",\"rows\":[[\"00123\",10],[\"007\",20]]}"), null);

        call(tool(mcp, 1000), Map.of("workflowId", "w-1", "index", 1, "name", "result.xlsx"));

        try (XSSFWorkbook wb = xlsx("result.xlsx")) {
            var sheet = wb.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("지역");
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("00123");
            assertThat(sheet.getRow(1).getCell(1).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(sheet.getRow(2).getCell(1).getNumericCellValue()).isEqualTo(20.0);
        }
    }

    @Test
    void rowsBeyondTheCapAreNotSaved_andTheAnswerSaysSo() throws Exception {
        StubQuvi mcp = new StubQuvi(List.of("{" + COLS + ",\"rows\":[[\"a\",1],[\"b\",2],[\"c\",3]]}"), null);

        Map<?, ?> r = call(tool(mcp, 2), Map.of("workflowId", "w-1", "index", 0, "name", "result.csv"));

        Map<?, ?> data = (Map<?, ?>) r.get("data");
        assertThat(data.get("rows")).isEqualTo(2);
        assertThat(data.get("truncated")).isEqualTo(true);
        assertThat(csv("result.csv")).doesNotContain("c,3");
    }

    @Test
    void aResultTheSourceCutUnderTheCapIsSavedAsTruncated_withANoteNotToTotalIt() throws Exception {
        StubQuvi mcp = new StubQuvi(List.of("{" + COLS + ",\"rows\":[[\"a\",1],[\"b\",2]],\"hasMore\":true}"), null);

        Map<?, ?> r = call(tool(mcp, 1000), Map.of("workflowId", "w-1", "index", 0, "name", "result.csv"));

        Map<?, ?> data = (Map<?, ?>) r.get("data");
        assertThat(data.get("rows")).isEqualTo(2);
        assertThat(data.get("truncated")).isEqualTo(true);
        assertThat(String.valueOf(data.get("note"))).contains("database source", "do not total");
    }

    @Test
    void aResultTheDataServerDoesNotKnowIsRefused_pointingAtAskData() throws Exception {
        Map<?, ?> r = call(tool(new StubQuvi(List.of(), "UNKNOWN"), 1000),
                Map.of("workflowId", "nope", "index", 0, "name", "result.csv"));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r)).contains(ToolResponse.FILE_NOT_FOUND).contains("data answer");
        assertThat(ws().resolveOutput(USER, SESSION, "result.csv")).isEmpty();
    }

    @Test
    void aRefusalForWantOfAnInquiryPurposeIsPassedOnAsAPrecondition_notAsWrongCoordinates() throws Exception {
        Map<?, ?> r = call(tool(new StubQuvi(List.of(), SaveResultToFileTool.INQUIRY_PURPOSE_REQUIRED), 1000),
                Map.of("workflowId", "w-1", "index", 0, "name", "result.csv"));

        assertThat(String.valueOf(r)).contains(ToolResponse.PRECONDITION_NOT_MET).contains("inquiry purpose")
                .doesNotContain("data answer of this conversation");
        assertThat(ws().resolveOutput(USER, SESSION, "result.csv")).isEmpty();
    }

    @Test
    void onlyCsvAndXlsxAreMade() throws Exception {
        Map<?, ?> r = call(tool(new StubQuvi(List.of(), null), 1000),
                Map.of("workflowId", "w-1", "index", 0, "name", "result.pdf"));

        assertThat(r.get("success")).isEqualTo(false);
        assertThat(String.valueOf(r)).contains(".csv").contains(".xlsx");
    }
}
