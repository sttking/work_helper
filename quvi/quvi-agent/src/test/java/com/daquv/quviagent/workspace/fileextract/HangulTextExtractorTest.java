package com.daquv.quviagent.workspace.fileextract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — 한글 문서는 hwp 로 저장했든 hwpx 로 저장했든 같은 글과 표로 읽히고, 표의 값은 제 열에 선다. 잠긴 문서·옛
 *          판·깨진 문서·상한을 넘는 문서는 저마다의 사유로 거절되고, 빈 글이나 앞부분이 온전한 문서인 척 나가지 않는다.
 * Rule: SBX-I22
 */
class HangulTextExtractorTest {

    private static final String REPORT = """
            분기 보고

            대외비

            | 구분 | 2026년 |  |
            | --- | --- | --- |
            |  | 1분기 | 2분기 |
            | 매출<br>(억원) | 10\\|20 | 30 |

            담당 부서가 확인한다""";

    private final FileTextExtractor extractor = new FileTextExtractor();

    @Test
    void theSameDocumentReadsTheSameFromEitherFormat() throws Exception {
        assertThat(extractor.extract("보고.hwp", HangulFixtures.hwpReport()).text()).isEqualTo(REPORT);
        assertThat(extractor.extract("보고.hwpx", HangulFixtures.hwpxReport()).text()).isEqualTo(REPORT);
    }

    @Test
    void theBytesDecideTheFormatNotTheExtension() throws Exception {
        assertThat(extractor.extract("보고.hwpx", HangulFixtures.hwpReport()).text()).isEqualTo(REPORT);
        assertThat(extractor.extract("보고.hwp", HangulFixtures.hwpxReport()).text()).isEqualTo(REPORT);
    }

    @Test
    void aTableInsideACellStaysInThatCell() throws Exception {
        String inner = "<hp:tbl><hp:tr><hp:tc><hp:subList><hp:p><hp:run><hp:t>%s</hp:t></hp:run></hp:p></hp:subList>"
                + "<hp:cellAddr colAddr=\"0\" rowAddr=\"0\"/></hp:tc><hp:tc><hp:subList><hp:p><hp:run>%s</hp:run></hp:p>"
                + "</hp:subList><hp:cellAddr colAddr=\"1\" rowAddr=\"0\"/></hp:tc></hp:tr></hp:tbl>";
        String nested = inner.formatted("바깥", inner.formatted("안쪽 하나", "<hp:t>안쪽 둘</hp:t>"));

        String text = extractor.extract("표.hwpx", HangulFixtures.hwpx(
                HangulFixtures.section("<hp:p><hp:run>" + nested + "</hp:run></hp:p>"), null)).text();

        assertThat(text).isEqualTo("| 바깥 | 안쪽 하나 / 안쪽 둘 |\n| --- | --- |");
    }

    @Test
    void aLockedOrOldDocumentIsRefusedWithItsOwnReason() throws Exception {
        byte[] body = new HangulFixtures.Records().paragraph(0, (char) 0, "잠긴 문서의 본문 자리").bytes();

        assertThat(refused("a.hwp", HangulFixtures.hwp(1 << 1, body))).contains("password-protected");
        assertThat(refused("a.hwp", HangulFixtures.hwp(1 << 2, body))).contains("for distribution");
        assertThat(refused("a.hwp", HangulFixtures.hwp(1 << 4, body))).contains("DRM");
        assertThat(refused("a.hwpx", HangulFixtures.hwpx("cipher",
                "<manifest><file-entry><encryption-data/></file-entry></manifest>"))).contains("password-protected");
        assertThat(refused("a.hwp", "HWP Document File V3.00 \u001a\1\2\3\4\5".getBytes(StandardCharsets.US_ASCII)))
                .contains("Hangul 97 or older");
    }

    @Test
    void aBrokenDocumentIsAFailureNotAnEmptyText() throws Exception {
        byte[] hwp = HangulFixtures.hwpReport();
        byte[] body = new HangulFixtures.Records().paragraph(0, (char) 0, "끝이 잘린 문서의 본문").bytes();

        assertThatThrownBy(() -> extractor.extract("a.hwp", Arrays.copyOf(hwp, hwp.length / 3)))
                .isInstanceOf(FileTextExtractException.class);
        assertThatThrownBy(() -> extractor.extract("a.hwp",
                HangulFixtures.hwp(0, Arrays.copyOf(body, body.length - 6)))).isInstanceOf(FileTextExtractException.class)
                .hasMessageContaining("cut short");
        assertThatThrownBy(() -> extractor.extract("a.hwpx", HangulFixtures.hwpx("<hs:sec", null)))
                .isInstanceOf(FileTextExtractException.class);
        assertThatThrownBy(() -> extractor.extract("a.hwp", FileFixtures.plainOle2()))
                .isInstanceOf(FileTextExtractException.class).hasMessageContaining("not a Hangul document");
    }

    @Test
    void aDocumentPastACapSaysSo() throws Exception {
        OoxmlLimits small = new OoxmlLimits(64 * 1024, 64 * 1024, 10);

        assertThat(HwpTextExtractor.extract(HangulFixtures.hwpInflatingTo(1024 * 1024), small).limit()).contains("inflates past");
        assertThat(HwpTextExtractor.extract(HangulFixtures.hwpReport(), small).limit()).contains("10 characters");
        assertThat(HwpxTextExtractor.extract(HangulFixtures.hwpxReport(), small).limit()).contains("10 characters");
        assertThat(HwpxTextExtractor.extract(
                HangulFixtures.hwpx(HangulFixtures.section(" ".repeat(1024 * 1024)), null), small).limit()).contains("inflates past");
    }

    @Test
    void aFewKilobytesCannotBecomeMillionsOfRecordsOrLevels() throws Exception {
        assertThatThrownBy(() -> HwpTextExtractor.extract(HangulFixtures.hwpInflatingTo(8 * 1024 * 1024)))
                .hasMessageContaining("records");
        assertThatThrownBy(() -> HwpxTextExtractor.extract(
                HangulFixtures.hwpx(HangulFixtures.section("<hp:p>".repeat(2000) + "</hp:p>".repeat(2000)), null)))
                .hasMessageContaining("nest past");
    }

    @Test
    void anHwpxCannotPullInAFileOfTheServer() throws Exception {
        String xml = "<?xml version=\"1.0\"?><!DOCTYPE s [<!ENTITY x SYSTEM \"file:///etc/hostname\">]>"
                + "<s><p><t>본문 뒤에 붙는 글 &x;</t></p></s>";

        assertThatThrownBy(() -> extractor.extract("a.hwpx", HangulFixtures.hwpx(xml, null)))
                .isInstanceOf(FileTextExtractException.class).hasMessageContaining("DOCTYPE");
    }

    private String refused(String name, byte[] content) {
        ExtractResult result = extractor.extract(name, content);
        assertThat(result.extracted()).isFalse();
        assertThat(result.text()).isEmpty();
        return result.reason();
    }
}
