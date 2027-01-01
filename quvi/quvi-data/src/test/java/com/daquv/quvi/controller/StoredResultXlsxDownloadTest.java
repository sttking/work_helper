package com.daquv.quvi.controller;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.QueryResult;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-28 v3.1.16 배포부터 대화 답의 결과를 xlsx 로 내려받을 수 없었다. 답의 결과 내려받기가 저장된
 *          결과 경로로 옮겨 가면서 그 경로에 CSV 만 있었다. 저장된 결과도 xlsx 로 나오고, 숫자는 숫자 셀이어야 한다.
 */
class StoredResultXlsxDownloadTest extends BaseIntegrationTest {

    private static final String OWNER = "u-xlsx-owner";

    @Autowired private Nl2sqlResultStorageService storage;
    @Autowired private WorkflowController controller;
    @Autowired private WorkflowRepository workflowRepository;

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void storedAnswerResultDownloadsAsXlsxWithNumericCells() throws Exception {
        UserFixtures.setAuthentication(UserFixtures.createUser(OWNER));
        List<Object[]> data = new ArrayList<>();
        data.add(new Object[]{"서울", 120});
        data.add(new Object[]{"부산", 80});
        QueryResult item = new QueryResult("SELECT region, amount FROM t", List.of(), new SqlResult(
                List.of(new ColumnHeader("region", ColumnType.VARCHAR), new ColumnHeader("amount", ColumnType.INTEGER)),
                data));
        item.setExecIndex(0);
        workflowRepository.save(Workflow.builder()
                .workflowId("wf-xlsx").userId(OWNER)
                .workflowStart(LocalDateTime.now()).workflowStatus(WorkflowStatus.completed)
                .build());
        storage.saveItem("wf-xlsx", OWNER, item);
        storage.finalizeTurn("wf-xlsx", OWNER,
                new Nl2sqlResultStorageService.TurnRecord(null, List.of(), List.of(item)));

        ResponseEntity<StreamingResponseBody> response = controller.getRowsXlsx("wf-xlsx", 0, false);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        response.getBody().writeTo(out);

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
            Sheet sheet = book.getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("region");
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("서울");
            assertThat(sheet.getRow(1).getCell(1).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(sheet.getRow(2).getCell(1).getNumericCellValue()).isEqualTo(80d);
            assertThat(sheet.getLastRowNum()).isEqualTo(2);
        }
    }
}
