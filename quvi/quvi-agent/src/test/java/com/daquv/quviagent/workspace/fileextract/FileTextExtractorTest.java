package com.daquv.quviagent.workspace.fileextract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Purpose: invariant — extractor가 <b>무엇을 긁고 무엇을 안 긁는지</b>, 그리고 <b>못 긁었을 때 어떻게
 * 말하는지</b>를 잠근다. 셋 다 깨져도 예외가 안 나서, 잠그지 않으면 사용자가 빈 문서를 등록하고
 * 나서야 드러난다.
 *
 * <p>이 계약의 정본은 여기다 — 이전 구현(분석의 pypdf/docx2txt)과의 동치가 아니다. 이관 시점의
 * 라이브 트래픽이 0 이라 대조할 산출물 자체가 없었고, 있었더라도 텍스트 추출에는 정답지가 없다.
 *
 */
@DisplayName("문서 추출 계약")
class FileTextExtractorTest {

    private final FileTextExtractor extractor = new FileTextExtractor();

    @Test
    @DisplayName("pdf — 페이지마다 텍스트를 긁고 페이지 수를 센다")
    void pdfTextAndPageCount() throws Exception {
        ExtractResult result = extractor.extract("manual.pdf",
                FileFixtures.pdf("first page has enough text", "second page too"));

        assertThat(result.extracted()).isTrue();
        assertThat(result.format()).isEqualTo("pdf");
        assertThat(result.pages()).isEqualTo(2);
        assertThat(result.text()).contains("first page").contains("second page");
        assertThat(result.reason()).isNull();
    }

    @Test
    @DisplayName("pdf 의 깨진 페이지는 그 페이지만 비우고, 몇 장이 깨졌는지와 첫 실패를 함께 돌려준다")
    void unreadablePdfPagesAreCountedNotFatal() throws Exception {
        PdfTextExtractor.PdfText result = PdfTextExtractor.extract(
                FileFixtures.pdfWithUnreadablePages("readable first page", 3));

        assertThat(result.pages()).isEqualTo(4);
        assertThat(result.text()).contains("readable first page");
        assertThat(result.failedPages()).isEqualTo(3);
        assertThat(result.firstPageError()).startsWith("page 2: ");
    }

    @Test
    @DisplayName("깨진 페이지가 있는 pdf 는 나머지 글이 넉넉해도 온전한 문서로 나가지 않고, 몇 장을 못 읽었는지 사유로 온다")
    void aPdfWithUnreadablePagesIsRefusedWithHowMany() throws Exception {
        ExtractResult result = extractor.extract("broken.pdf",
                FileFixtures.pdfWithUnreadablePages("readable first page with enough text", 3));

        assertThat(result.extracted()).isFalse();
        // noText 면 입력 칸만 뽑은 글이 온전한 문서처럼 나간다.
        assertThat(result.noText()).isFalse();
        assertThat(result.reason()).contains("3 of its 4 pages could not be read");
    }

    @Test
    @DisplayName("docx — 머리말·본문·표·꼬리말을 긁는다")
    void docxCoversHeaderBodyTableFooter() throws Exception {
        ExtractResult result = extractor.extract("report.docx",
                FileFixtures.docx("머리말 텍스트", "본문 문단입니다", "표 안의 값", "꼬리말 텍스트"));

        assertThat(result.extracted()).isTrue();
        assertThat(result.format()).isEqualTo("docx");
        assertThat(result.text())
                .contains("머리말 텍스트")
                .contains("본문 문단입니다")
                .contains("표 안의 값")
                .contains("꼬리말 텍스트");
    }

    @Test
    @DisplayName("docx 는 페이지 수를 세지 않는다 — 파일에 페이지 개념이 없다")
    void docxHasNoPageCount() throws Exception {
        assertThat(extractor.extract("report.docx",
                FileFixtures.docx(null, "본문만 있는 충분히 긴 문서입니다", null, null)).pages())
                .isNull();
    }

    @Test
    @DisplayName("텍스트 레이어 없는 pdf — 빈 성공이 아니라 사유를 단 실패로 온다")
    void scannedPdfSignalsWeakInsteadOfEmptySuccess() throws Exception {
        ExtractResult result = extractor.extract("scan.pdf", FileFixtures.pdf());

        assertThat(result.extracted()).isFalse();
        assertThat(result.reason()).contains("scanned/image-only");
        assertThat(result.text()).isEmpty();
    }

    @Test
    @DisplayName("임계값 미만은 약함 — 성공/실패를 가르는 것은 길이 하나다")
    void thresholdDecidesWeakness() throws Exception {
        byte[] shortPdf = FileFixtures.pdf("hi");

        assertThat(new FileTextExtractor(16).extract("t.pdf", shortPdf).extracted()).isFalse();
        assertThat(new FileTextExtractor(1).extract("t.pdf", shortPdf).extracted()).isTrue();
    }

    @Test
    @DisplayName("깨진 파일은 약함 신호가 아니라 예외다 — '못 읽었다'와 '읽었는데 비었다'는 다르다")
    void corruptFileThrowsRatherThanSignallingWeak() {
        assertThatThrownBy(() -> extractor.extract("broken.pdf", "not a pdf at all".getBytes()))
                .isInstanceOf(FileTextExtractException.class);
    }

    @Test
    @DisplayName("암호 걸린 docx·pptx — '깨진 파일' 이 아니라 암호 사유를 단 실패로 온다")
    void encryptedOoxmlSignalsPasswordNotBrokenFile() throws Exception {
        ExtractResult docx = extractor.extract("locked.docx",
                FileFixtures.encrypted(FileFixtures.docx(null, "암호 뒤에 있는 충분히 긴 본문입니다", null, null)));
        ExtractResult pptx = extractor.extract("locked.pptx",
                FileFixtures.encrypted(FileFixtures.pptx("글 상자", "표 안의 값", "노트", "그룹 안의 글")));

        for (ExtractResult result : new ExtractResult[]{docx, pptx}) {
            assertThat(result.extracted()).isFalse();
            assertThat(result.reason()).contains("password-protected");
            assertThat(result.text()).isEmpty();
        }
    }

    @Test
    @DisplayName("확장자만 바꾼 옛 바이너리 Office 파일 — POI 내부 문구가 아니라 docx 가 아니라고 말한다")
    void plainOle2UnderDocxExtensionSaysNotADocx() {
        assertThatThrownBy(() -> extractor.extract("legacy.docx", FileFixtures.plainOle2()))
                .isInstanceOf(FileTextExtractException.class)
                .hasMessageContaining("not a docx")
                .hasMessageNotContaining("HSSF");
    }

    @Test
    @DisplayName("pptx — 슬라이드마다 머리를 달고 글 상자·표·그룹·발표자 노트를 긁는다")
    void pptxCoversBoxTableGroupNotesBySlide() throws Exception {
        ExtractResult result = extractor.extract("deck.pptx",
                FileFixtures.pptx("첫 장의 글 상자", "표 안의 값", "발표자 노트 문장", "그룹 안의 글"));

        assertThat(result.extracted()).isTrue();
        assertThat(result.pages()).as("슬라이드 수").isEqualTo(2);
        assertThat(result.text())
                .contains("[Slide 1]").contains("첫 장의 글 상자").contains("표 안의 값").contains("발표자 노트 문장")
                .contains("[Slide 2]").contains("그룹 안의 글");
        assertThat(result.text().indexOf("표 안의 값")).isLessThan(result.text().indexOf("[Slide 2]"));
    }

    @Test
    @DisplayName("확장자 라우팅 — pdf/docx/pptx/hwp/hwpx 밖은 거절")
    void unsupportedExtensionIsRejected() {
        assertThatThrownBy(() -> extractor.extract("sheet.xlsx", new byte[]{1, 2, 3}))
                .isInstanceOf(UnsupportedFormatException.class);
        assertThatThrownBy(() -> extractor.extract("noext", new byte[]{1, 2, 3}))
                .isInstanceOf(UnsupportedFormatException.class);
    }

    @Test
    @DisplayName("확장자는 대소문자를 가리지 않는다")
    void extensionIsCaseInsensitive() throws Exception {
        assertThat(extractor.extract("MANUAL.PDF",
                FileFixtures.pdf("enough text to pass the floor")).extracted()).isTrue();
    }

    @Test
    @DisplayName("docx 텍스트 박스 안의 글도 긁는다 — 도형뿐인 문서가 빈 문서로 등록되지 않는다")
    void docxReachesIntoTextBoxes() throws Exception {
        byte[] shapeOnly = RawDocx.withDocumentXml("""
                <?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                            xmlns:v="urn:schemas-microsoft-com:vml">
                  <w:body><w:p><w:r><w:pict><v:shape><v:textbox><w:txbxContent>
                    <w:p><w:r><w:t>도형 안에만 있는 충분히 긴 텍스트입니다</w:t></w:r></w:p>
                  </w:txbxContent></v:textbox></v:shape></w:pict></w:r></w:p></w:body>
                </w:document>
                """);

        ExtractResult result = extractor.extract("shapes.docx", shapeOnly);

        assertThat(result.text()).contains("도형 안에만 있는 충분히 긴 텍스트입니다");
        assertThat(result.extracted()).isTrue();
    }
}
