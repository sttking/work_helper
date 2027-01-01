package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.poifs.crypt.EncryptionInfo;
import org.apache.poi.poifs.crypt.EncryptionMode;
import org.apache.poi.poifs.crypt.Encryptor;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;

import com.daquv.quviagent.workspace.DocumentConverter.Conversion;
import com.daquv.quviagent.workspace.PreviewException.Reason;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * invariant — a document is shown as its content is, not as its name says; what cannot be shown says which of the known reasons
 * it is; a workbook shows the sheets, texts and shapes a person sees in Excel; and one document opened by several people at once is
 * converted once.
 *
 * Rule: CNM-I27
 */
class FilePreviewsTest {

    private static final long LIMIT = 4 * 1024 * 1024;

    @TempDir
    Path dir;

    private long limit = LIMIT;
    private final AtomicInteger conversions = new AtomicInteger();
    private byte[] converted = "%PDF-1.7 made".getBytes(StandardCharsets.UTF_8);

    private FilePreviews with(DocumentConverter converter) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (converter != null) {
            beans.addBean("converter", converter);
        }
        return new FilePreviews(beans.getBeanProvider(DocumentConverter.class), new FileTextExtractor(),
                new AttachmentCaps.Fixed(0, 0, 0, 0, 0, limit), 2);
    }

    private FilePreviews converting() {
        return with((file, conversion) -> {
            conversions.incrementAndGet();
            return new DocumentConverter.Converted(converted, List.of("없는 글꼴"));
        });
    }

    // ===== 문서 =====

    @Test
    void aDocumentIsConvertedOnceUntilItChanges() throws Exception {
        FilePreviews previews = converting();
        Path file = docx("보고서.docx", "분기 보고서의 본문입니다. 매출이 늘었습니다.");

        assertThat(((FilePreview.Pdf) previews.of(file)).bytes()).isEqualTo(converted);
        assertThat(((FilePreview.Pdf) previews.of(file)).missingFonts()).as("kept with the pages").containsExactly("없는 글꼴");
        assertThat(conversions).hasValue(1);

        docx("보고서.docx", "고친 본문은 앞의 것보다 깁니다. 그래서 크기가 달라집니다.");
        previews.of(file);
        assertThat(conversions).hasValue(2);
    }

    @Test
    void peopleWhoOpenOneDocumentTogetherWaitForOneConversion() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        FilePreviews previews = with((file, conversion) -> {
            conversions.incrementAndGet();
            started.countDown();
            try {
                go.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return new DocumentConverter.Converted(converted, List.of());
        });
        Path file = docx("a.docx", "본문");
        ExecutorService people = Executors.newFixedThreadPool(3);
        try {
            Future<FilePreview> first = people.submit(() -> previews.of(file));
            started.await(10, TimeUnit.SECONDS);
            List<Future<FilePreview>> rest = List.of(people.submit(() -> previews.of(file)), people.submit(() -> previews.of(file)));
            go.countDown();
            first.get(10, TimeUnit.SECONDS);
            for (Future<FilePreview> f : rest) {
                assertThat(((FilePreview.Pdf) f.get(10, TimeUnit.SECONDS)).bytes()).isEqualTo(converted);
            }
        } finally {
            people.shutdownNow();
        }
        assertThat(conversions).hasValue(1);
    }

    // The gap: a latecomer finds nothing kept, and the one before finishes whole before the latecomer takes the place.
    @Test
    void oneWhoTakesThePlaceJustAfterAnotherFinishedUsesWhatWasMade() throws Exception {
        FilePreviews previews = converting();
        Path file = docx("a.docx", "본문");
        AtomicInteger places = new AtomicInteger();
        ReflectionTestUtils.setField(previews, "converting", new ConcurrentHashMap<Object, Object>() {
            @Override
            public Object putIfAbsent(Object key, Object mine) {
                if (places.getAndIncrement() == 0) {
                    try {
                        previews.of(file);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
                return super.putIfAbsent(key, mine);
            }
        });

        assertThat(((FilePreview.Pdf) previews.of(file)).bytes()).isEqualTo(converted);
        assertThat(places).as("both came to take the place").hasValue(2);
        assertThat(conversions).hasValue(1);
    }

    @Test
    void whereNothingConvertsTheWordsAreShownWithoutTheirLayout() throws Exception {
        FilePreview shown = with(null).of(docx("a.docx", "변환기가 없는 서버에서도 글은 읽을 수 있습니다."));

        assertThat(((FilePreview.Text) shown).text()).contains("글은 읽을 수 있습니다");
        assertThat(((FilePreview.Text) shown).cut()).isFalse();
        assertThat(reason(with(null), docx("empty.docx", ""))).isEqualTo(Reason.UNAVAILABLE);
    }

    @Test
    void whereNothingConvertsTheWordsOfAMisnamedDocumentAreShownToo() throws Exception {
        for (String name : List.of("a.doc", "a.rtf")) {
            assertThat(((FilePreview.Text) with(null).of(docx(name, "이름만 옛 형식인 문서의 글도 읽을 수 있습니다."))).text()).as(name)
                    .contains("문서의 글도 읽을 수 있습니다");
        }
        try (XMLSlideShow show = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            show.createSlide().createTextBox().setText("이름만 옛 형식인 발표 자료의 글도 읽을 수 있습니다.");
            show.write(out);
            assertThat(((FilePreview.Text) with(null).of(file("a.ppt", out.toByteArray()))).text()).contains("발표 자료의 글도 읽을 수 있습니다");
        }
    }

    @Test
    void whatCannotBeShownSaysWhy() throws Exception {
        FilePreviews previews = converting();
        byte[] whole = Files.readAllBytes(docx("a.docx", "본문"));

        assertThat(reason(previews, locked("locked.docx", whole))).isEqualTo(Reason.LOCKED);
        assertThat(reason(previews, locked("locked.xlsx", bytes(new XSSFWorkbook())))).isEqualTo(Reason.LOCKED);
        assertThat(reason(previews, file("name.docx", "<html>not a document</html>".getBytes(StandardCharsets.UTF_8)))).isEqualTo(Reason.BROKEN);
        assertThat(reason(previews, file("name.pdf", whole))).isEqualTo(Reason.BROKEN);
        assertThat(reason(previews, file("cut.xlsx", java.util.Arrays.copyOf(bytes(new XSSFWorkbook()), 900)))).isEqualTo(Reason.BROKEN);
        assertThat(reason(previews, file("empty.pptx", new byte[0]))).isEqualTo(Reason.BROKEN);
        assertThat(reason(previews, file("big.pdf", new byte[(int) LIMIT + 1]))).isEqualTo(Reason.TOO_LARGE);
        assertThat(reason(previews, file("page.html", whole))).isEqualTo(Reason.UNSUPPORTED);
        assertThat(conversions).as("none of them reached the converter").hasValue(0);
    }

    // Korean offices still pass around .doc and .ppt, and a .doc that is a docx or an RTF inside.
    @Test
    void anOldDocumentGoesToTheConverterAsWhatItsBytesSay() throws Exception {
        List<DocumentConverter.Conversion> asked = new ArrayList<>();
        FilePreviews previews = with((file, conversion) -> {
            asked.add(conversion);
            return new DocumentConverter.Converted(converted, List.of());
        });
        byte[] word = ole("WordDocument", new byte[64]);
        byte[] slides = ole("PowerPoint Document", new byte[64]);
        byte[] rtf = "{\\rtf1 x}".getBytes(StandardCharsets.US_ASCII);
        for (Path file : List.of(file("a.doc", word), file("b.docx", word), file("c.doc", Files.readAllBytes(docx("x.docx", "본문"))),
                file("d.doc", rtf), file("e.rtf", rtf), file("f.ppt", slides))) {
            assertThat(((FilePreview.Pdf) previews.of(file)).bytes()).isEqualTo(converted);
        }
        assertThat(asked).containsExactly(Conversion.DOC_TO_PDF, Conversion.DOC_TO_PDF, Conversion.DOCX_TO_PDF, Conversion.RTF_TO_PDF,
                Conversion.RTF_TO_PDF, Conversion.PPT_TO_PDF);

        byte[] lockedWord = new byte[64];
        lockedWord[11] = 1;
        byte[] lockedUser = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xDF, (byte) 0xC4, (byte) 0xD1, (byte) 0xF3};
        assertThat(reason(previews, file("locked.doc", ole("WordDocument", lockedWord)))).isEqualTo(Reason.LOCKED);
        assertThat(reason(previews, file("locked.ppt", ole("Current User", lockedUser)))).isEqualTo(Reason.LOCKED);
        assertThat(reason(previews, file("sheet.doc", bytes(new HSSFWorkbook())))).isEqualTo(Reason.BROKEN);
        assertThat(reason(previews, file("cut.doc", java.util.Arrays.copyOf(word, 600)))).isEqualTo(Reason.BROKEN);
        assertThat(reason(with(null), file("a.doc", word))).as("no words are drawn from it either").isEqualTo(Reason.UNAVAILABLE);
        assertThat(asked).as("none of these reached the converter").hasSize(6);
    }

    private static byte[] ole(String stream, byte[] content) throws Exception {
        try (POIFSFileSystem fs = new POIFSFileSystem(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            fs.createDocument(new ByteArrayInputStream(content), stream);
            fs.writeFilesystem(out);
            return out.toByteArray();
        }
    }

    @Test
    void withNoLimitALargeFileIsShownInAShapeItsSizeAllows() throws Exception {
        limit = 0;
        byte[] pdf = new byte[(int) LIMIT * 2];
        System.arraycopy("%PDF-1.7".getBytes(StandardCharsets.UTF_8), 0, pdf, 0, 8);
        Path stored = file("big.pdf", pdf);
        assertThat(with(null).of(stored)).as("not read into memory").isEqualTo(new FilePreview.StoredPdf(stored));

        BufferedImage wide = new BufferedImage(9000, 6000, BufferedImage.TYPE_BYTE_GRAY);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(wide, "png", png);
        FilePreview.Picture picture = (FilePreview.Picture) with(null).of(file("wide.png", png.toByteArray()));
        BufferedImage shown = ImageIO.read(new ByteArrayInputStream(picture.bytes()));
        assertThat(shown.getWidth()).isEqualTo(3000);
        assertThat(shown.getHeight()).isEqualTo(2000);
    }

    // ===== 엑셀 =====

    @Test
    void aWorkbookWhoseTextsDoNotFitInMemoryShowsTheOnesInSight() throws Exception {
        // 문자열 표가 상한(32MB)을 넘고, 보이는 칸이 표의 끝을 가리킨다.
        int fillers = 3400;
        String filler = "가나다라마바사".repeat(500);
        StringBuilder strings = new StringBuilder("<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        for (int i = 0; i < fillers; i++) {
            strings.append("<si><t>").append(i).append(filler).append("</t></si>");
        }
        strings.append("<si><r><t>끝의 </t></r><r><t>글</t></r><rPh sb=\"0\" eb=\"1\"><t>후리</t></rPh></si></sst>");
        XSSFWorkbook book = new XSSFWorkbook();
        Row row = book.createSheet().createRow(0);
        row.createCell(0).setCellValue("첫 글");
        row.createCell(1).setCellValue("둘째 글");

        Path file = file("strings.xlsx", withParts(bytes(book), Map.of(
                "xl/sharedStrings.xml", strings.toString(),
                "xl/worksheets/sheet1.xml", "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>"
                        + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>7</v></c><c r=\"B1\" t=\"s\"><v>" + fillers + "</v></c></row></sheetData></worksheet>")));
        limit = 0;

        List<FilePreview.Cell> cells = ((FilePreview.Sheets) with(null).of(file)).sheets().get(0).rows().get(0).cells();

        assertThat(cells.get(0).text()).startsWith("7가나다").endsWith("…");
        assertThat(cells.get(1).text()).isEqualTo("끝의 글");
    }

    @Test
    void aWorkbookShowsWhatAPersonSeesInExcel() throws Exception {
        for (Workbook book : List.of(new XSSFWorkbook(), new HSSFWorkbook())) {
            Sheet sheet = book.createSheet("요약");
            sheet.setColumnWidth(0, 20 * 256);
            sheet.setColumnHidden(2, true);
            Row title = sheet.createRow(0);
            title.createCell(0).setCellValue("지역별 실적");
            title.getCell(0).setCellStyle(titleStyle(book));
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, 3));
            Row row = sheet.createRow(4);
            cell(book, row, 0, 1204000, "#,##0");
            cell(book, row, 1, 0.3106, "0.0%");
            cell(book, row, 2, 46000, "yyyy-mm-dd");
            row.createCell(3).setCellValue(true);
            book.createSheet("숨김").createRow(0).createCell(0).setCellValue("보이지 않는다");
            book.setSheetHidden(1, true);
            book.createSheet("둘째 시트");

            // xls 를 xlsx 라는 이름으로 두어도 바이트를 보고 연다.
            FilePreview.Sheets shown = (FilePreview.Sheets) with(null).of(file("book.xlsx", bytes(book)));

            assertThat(shown.sheets()).extracting(FilePreview.Sheet::name).containsExactly("요약", "둘째 시트");
            FilePreview.Sheet first = shown.sheets().get(0);
            assertThat(first.rows()).extracting(FilePreview.Row::n).containsExactly(1, 5);
            assertThat(first.rows().get(1).cells()).extracting(FilePreview.Cell::text)
                    .containsExactly("1,204,000", "31.1%", "2025-12-09", "TRUE");
            assertThat(first.merges()).singleElement().isEqualTo(new int[] {1, 0, 1, 4});
            assertThat(first.columns()).anyMatch(c -> c.at() == 2 && c.hidden()).anyMatch(c -> c.at() == 0 && c.width() >= 20);
            FilePreview.Style style = shown.styles().get(first.rows().get(0).cells().get(0).style());
            assertThat(style).isEqualTo(new FilePreview.Style(true, false, false, false, false, "center", "#ff0000", "#ffff00"));
            assertThat(shown.styles().get(first.rows().get(1).cells().get(0).style()).align()).as("a number stands right").isEqualTo("right");
            assertThat(first.more()).isFalse();
        }
    }

    @Test
    void aDateIsWrittenAsKoreanExcelWritesIt() {
        // 2026-12-03 (목) 13:05:09
        double at = 46359 + (13 * 3600 + 5 * 60 + 9) / 86400d;
        Map<String, String> wanted = new LinkedHashMap<>();
        wanted.put("yyyy\"년\" m\"월\" d\"일\"", "2026년 12월 3일");
        wanted.put("yyyy년 mm월 dd일 aaaa", "2026년 12월 03일 목요일");
        wanted.put("[$-412]yy/m/d (ddd)", "26/12/3 (목)");
        wanted.put("d-mmm-yy", "3-Dec-26");
        wanted.put("yyyy\\-mm\\-dd;@", "2026-12-03");
        wanted.put("[$-412]AM/PM h:mm", "오후 1:05");
        wanted.put("h:mm:ss AM/PM", "1:05:09 PM");
        wanted.put("mm:ss", "05:09");
        wanted.put("[h]:mm", (46359 * 24 + 13) + ":05");
        wanted.forEach((format, text) -> assertThat(SheetDates.text(at, 200, format, false)).as(format).isEqualTo(text));
        assertThat(SheetDates.text(at, 14, "m/d/yy", false)).as("the format Excel leaves to the PC's language").isEqualTo("2026-12-03");
        for (String number : List.of("General", "#,##0", "0.0%", "#,##0\"원\"", "@", "_-* #,##0_-;-* #,##0_-", "[Red]0")) {
            assertThat(SheetDates.text(at, 200, number, false)).as(number).isNull();
        }
    }

    @Test
    void aSheetPastTheRangeSaysThereIsMore() throws Exception {
        XSSFWorkbook book = new XSSFWorkbook();
        Sheet sheet = book.createSheet();
        for (int r = 0; r < SheetPreviews.MAX_ROWS + 5; r++) {
            sheet.createRow(r).createCell(0).setCellValue(r);
        }

        FilePreview.Sheet shown = ((FilePreview.Sheets) with(null).of(file("long.xlsx", bytes(book)))).sheets().get(0);

        assertThat(shown.rows()).hasSize(SheetPreviews.MAX_ROWS);
        assertThat(shown.more()).isTrue();
    }

    @Test
    void aSheetThatDeclaresColumnsAndRowsWithoutEndIsHeldToTheRange() throws Exception {
        String one = "<row r=\"1\"><c r=\"A1\"><v>7</v></c></row>";

        FilePreview.Sheet below = sheetOf("<cols><col min=\"-2000000000\" max=\"2\"/></cols><sheetData>" + one + "</sheetData>");
        assertThat(below.columns()).extracting(FilePreview.Column::at).containsExactly(0, 1);
        assertThat(below.rows().get(0).cells().get(0).text()).isEqualTo("7");

        FilePreview.Sheet again = sheetOf("<cols>" + "<col min=\"1\" max=\"16384\" width=\"9\"/>".repeat(5000) + "</cols><sheetData>"
                + one.repeat(SheetPreviews.MAX_ROWS + 5) + "</sheetData>");
        assertThat(again.columns()).hasSize(SheetPreviews.MAX_COLUMNS);
        assertThat(again.rows()).hasSize(SheetPreviews.MAX_ROWS);
        assertThat(again.more()).isTrue();
    }

    /** 엑셀이 쓰지 않는 시트 — 다른 part 는 온전한 xlsx 에서 시트의 xml 만 바꾼다. */
    private FilePreview.Sheet sheetOf(String inside) throws IOException {
        byte[] book = withParts(bytes(new XSSFWorkbook()), Map.of("xl/worksheets/sheet1.xml",
                "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" + inside + "</worksheet>"));
        return ((FilePreview.Sheets) with(null).of(file("crafted.xlsx", book))).sheets().get(0);
    }

    private static byte[] withParts(byte[] book, Map<String, String> parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipInputStream from = new ZipInputStream(new ByteArrayInputStream(book)); ZipOutputStream to = new ZipOutputStream(out)) {
            // 되풀이뿐인 xml 은 너무 잘 줄어 압축비 상한에 먼저 걸린다.
            to.setLevel(Deflater.NO_COMPRESSION);
            for (ZipEntry entry = from.getNextEntry(); entry != null; entry = from.getNextEntry()) {
                to.putNextEntry(new ZipEntry(entry.getName()));
                String part = parts.get(entry.getName());
                to.write(part == null ? from.readAllBytes() : part.getBytes(StandardCharsets.UTF_8));
            }
        }
        return out.toByteArray();
    }

    @Test
    void aFormulaSavedWithoutItsValueIsCalculatedWhereItCanBeAndShownAsWrittenElsewhere() throws Exception {
        Path file = file("made.xlsx", bytes(sum(false)));

        FilePreview.Sheet asWritten = ((FilePreview.Sheets) with(null).of(file)).sheets().get(0);
        assertThat(asWritten.rows().get(0).cells().get(2).text()).isEqualTo("=SUM(A1:B1)");
        assertThat(asWritten.formulas()).isTrue();

        converted = bytes(sum(true));
        FilePreview.Sheet calculated = ((FilePreview.Sheets) converting().of(file)).sheets().get(0);
        assertThat(calculated.rows().get(0).cells().get(2).text()).isEqualTo("7");
        assertThat(calculated.formulas()).isFalse();

        FilePreviews failing = with((f, conversion) -> {
            assertThat(conversion).isEqualTo(Conversion.XLSX_CALCULATED);
            throw new PreviewException(Reason.FAILED, "no");
        });
        assertThat(((FilePreview.Sheets) failing.of(file)).sheets().get(0).formulas()).isTrue();
    }

    private static XSSFWorkbook sum(boolean calculated) {
        XSSFWorkbook book = new XSSFWorkbook();
        Row row = book.createSheet().createRow(0);
        row.createCell(0).setCellValue(3);
        row.createCell(1).setCellValue(4);
        row.createCell(2).setCellFormula("SUM(A1:B1)");
        if (calculated) {
            book.getCreationHelper().createFormulaEvaluator().evaluateAll();
        }
        return book;
    }

    private static CellStyle titleStyle(Workbook book) {
        Font font = book.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.RED.getIndex());
        CellStyle style = book.createCellStyle();
        style.setFont(font);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setFillForegroundColor(IndexedColors.YELLOW.getIndex());
        return style;
    }

    private static void cell(Workbook book, Row row, int column, double value, String format) {
        CellStyle style = book.createCellStyle();
        style.setDataFormat(book.createDataFormat().getFormat(format));
        row.createCell(column).setCellValue(value);
        row.getCell(column).setCellStyle(style);
    }

    // ===== 파일 =====

    private Reason reason(FilePreviews previews, Path file) {
        PreviewException refused = catchThrowableOfType(PreviewException.class, () -> previews.of(file));
        assertThat(refused).as(file.getFileName().toString()).isNotNull();
        return refused.reason();
    }

    private Path file(String name, byte[] bytes) throws IOException {
        return Files.write(dir.resolve(name), bytes);
    }

    private Path docx(String name, String words) throws IOException {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.createParagraph().createRun().setText(words);
            document.write(out);
            return file(name, out.toByteArray());
        }
    }

    private static byte[] bytes(Workbook book) throws IOException {
        try (book; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (book.getNumberOfSheets() == 0) {
                book.createSheet();
            }
            book.write(out);
            return out.toByteArray();
        }
    }

    private Path locked(String name, byte[] ooxml) throws Exception {
        try (POIFSFileSystem fs = new POIFSFileSystem(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Encryptor encryptor = new EncryptionInfo(EncryptionMode.agile).getEncryptor();
            encryptor.confirmPassword("secret");
            try (OPCPackage pkg = OPCPackage.open(new ByteArrayInputStream(ooxml)); OutputStream inside = encryptor.getDataStream(fs)) {
                pkg.save(inside);
            }
            fs.writeFilesystem(out);
            return file(name, out.toByteArray());
        }
    }

    @Test
    void aZipIsShownAsWhatItHolds_withTheNamesAPersonGaveThem() throws IOException {
        Path zip = dir.resolve("묶음.zip");
        for (String charset : List.of("MS949", "UTF-8")) {
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip), Charset.forName(charset))) {
                out.putNextEntry(new ZipEntry("보고/"));
                out.putNextEntry(new ZipEntry("보고/매출.txt"));
                out.write(new byte[1234]);
            }
            FilePreview.Archive shown = (FilePreview.Archive) with(null).of(zip);
            assertThat(shown.entries()).singleElement().satisfies(e -> {
                assertThat(e.name()).isEqualTo("보고/매출.txt");
                assertThat(e.size()).isEqualTo(1234);
            });
            assertThat(shown.files()).isEqualTo(1);
            assertThat(shown.locked()).isFalse();
        }
        Files.write(zip, new byte[] {'P', 'K', 3, 4, 0, 0});
        assertThat(catchThrowableOfType(PreviewException.class, () -> with(null).of(zip)).reason()).isEqualTo(Reason.BROKEN);
    }
}
