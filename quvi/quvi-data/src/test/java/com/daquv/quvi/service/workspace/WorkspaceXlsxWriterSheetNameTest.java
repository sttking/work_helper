package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import com.daquv.quvi.service.workspace.WorkspaceXlsxWriter.SheetData;

/**
 * Purpose: incident — 앞이나 끝이 ' 인 시트 이름(예: {@code '24 sales}, 31자 경계에서 ' 로 끝나는 이름)이
 *          createSheet 를 던지게 해 WriteFile 이 INVALID_ARGUMENT 로 거절되던 문제. 정리된 이름은 항상 열리는 통합문서가 된다.
 */
// 이 클래스는 JVM 기본 로케일을 바꾼다 — 클래스가 동시에 도는 중에는 다른 테스트가 터키어 로케일을 만나
// toLowerCase·parse·숫자 서식이 어긋난다. 혼자 돌게 한다.
@Isolated
class WorkspaceXlsxWriterSheetNameTest {

    private static SheetData sheet(String name) {
        return new SheetData(name, List.of("a"), List.of(List.of("1")), List.of());
    }

    private static List<String> sheetNames(List<SheetData> sheets) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(WorkspaceXlsxWriter.write(sheets)))) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < wb.getNumberOfSheets(); i++) names.add(wb.getSheetName(i));
            return names;
        }
    }

    @Test
    void apostropheAtEitherEndIsReplaced() throws Exception {
        String cutEndsWithApostrophe = "x".repeat(30) + "'y";
        assertThat(sheetNames(List.of(sheet("'24 sales"), sheet("Q1'"), sheet(cutEndsWithApostrophe))))
                .containsExactly("_24 sales", "Q1_", "x".repeat(30) + "_");
    }

    @Test
    void duplicateCheckIgnoresCaseWithoutDefaultLocale() throws Exception {
        Locale saved = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertThat(sheetNames(List.of(sheet("ID"), sheet("id")))).containsExactly("ID", "id (2)");
        } finally {
            Locale.setDefault(saved);
        }
    }
}
