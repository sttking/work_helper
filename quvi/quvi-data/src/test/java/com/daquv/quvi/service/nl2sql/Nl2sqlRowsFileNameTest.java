package com.daquv.quvi.service.nl2sql;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 호출자가 고른 workflowId 는 결과 행 파일의 내려받기 헤더에 매개변수를 더하지 못한다. 결과 파일 링크로
 * 그 파일을 받는 다른 사람이 저장하는 이름은 늘 {@code <workflowId>-<index>.csv|xlsx} 다.
 */
@DisplayName("결과 행 파일의 Content-Disposition 은 workflowId 로 매개변수를 더할 수 없다")
class Nl2sqlRowsFileNameTest {

    private static final String HOSTILE_ID = "wf\"; filename*=UTF-8''evil.exe; x=\"";

    @Test
    @DisplayName("따옴표·세미콜론이 든 workflowId 도 filename 과 filename* 두 매개변수 안에 갇히고, 저장 이름은 .csv 로 끝난다")
    void csvNameStaysInsideItsParameters() {
        assertConfined(Nl2sqlRowsFileService.CSV, HOSTILE_ID + "-0.csv");
    }

    @Test
    @DisplayName("xlsx 도 같다")
    void xlsxNameStaysInsideItsParameters() {
        assertConfined(Nl2sqlRowsFileService.XLSX, HOSTILE_ID + "-0.xlsx");
    }

    private static void assertConfined(String format, String expectedName) {
        Nl2sqlRowsFileService service = new Nl2sqlRowsFileService(mock(Nl2sqlResultRowsService.class));

        String header = service.file(HOSTILE_ID, 0, format).response().getHeaders()
                .getFirst(HttpHeaders.CONTENT_DISPOSITION);

        // 따옴표 안의 ASCII fallback 하나와 구분자 없는 filename* 하나 — 그 밖의 매개변수는 없다.
        assertThat(header).matches("attachment; filename=\"[^\"\\\\]*\"; filename\\*=UTF-8''[^;\"\\s]*");
        assertThat(ContentDisposition.parse(header).getFilename()).isEqualTo(expectedName);
    }
}
