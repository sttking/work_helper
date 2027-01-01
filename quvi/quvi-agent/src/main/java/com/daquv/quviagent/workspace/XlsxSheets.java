package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.opc.ContentTypes;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFRelation;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import com.daquv.quviagent.workspace.fileextract.SafeXml;
import com.daquv.quviagent.workspace.fileextract.ZipBombGuard;

/**
 * xlsx 시트를 SAX 로 흘려 읽는다 — 워크북을 힙에 펼치지 않는다.
 *
 * <p>{@code XSSFWorkbook}(usermodel)은 통째로 객체 그래프를 만들어 한도의 인공 천장이 된다.
 * 여기서는 시트 XML 을 이벤트로 지나가며 행을 하나씩 흘려보낸다 — 호출자가 agent 의 글자 예산에 싣는 동안
 * 워크북 전체가 힙에 서지 않는다.
 *
 * <p>날짜 서식이 걸린 수치는 POI 의 이벤트 handler(XSSFSheetXMLHandler)와 같은 방식({@link DateUtil}·
 * {@link DataFormatter})으로 사람이 읽는 표기로 풀고, 다른 수치는 저장된 원값 그대로 준다.
 *
 * <p>POI 가 여는 part 중 시트 말고는 힙에 쥐거나 DOM 으로 펼친다(shared strings·styles·theme·rels). 그래서 그 part 들은
 * 열기 전에 풀린 크기를 잰다 — {@link ZipBombGuard} 의 엔트리 상한은 SAX 로 흘리는 시트 때문에 낮출 수 없다.
 */
public final class XlsxSheets {

    private XlsxSheets() {
    }

    /** 시트 하나를 만난 순간 호출된다. 시트 순서는 워크북 순서(결정적). */
    public interface SheetVisitor {
        void visit(String sheetName, RowFeed feed) throws IOException;
    }

    /**
     * 그 시트의 행을 순서대로 흘려준다. <b>한 번만 호출할 수 있다</b> — 시트 XML 을 앞으로만 읽는다.
     */
    public interface RowFeed {
        /** {@code row} 는 시트의 행 번호(1부터) — 빈 행은 건너뛰므로 앞 행 번호 + 1 이 아닐 수 있다. */
        void forEachNumberedRow(NumberedRowConsumer consumer) throws IOException;

        default void forEachRow(RowConsumer consumer) throws IOException {
            forEachNumberedRow((row, values) -> consumer.accept(values));
        }
    }

    public interface RowConsumer {
        void accept(List<String> values) throws IOException;
    }

    public interface NumberedRowConsumer {
        void accept(long row, List<String> values) throws IOException;
    }

    // docx·pptx 의 part 상한과 같은 자리. shared strings 는 SAX 로 읽어도 문자열 전부를 힙에 쥔다.
    private static final long MAX_PART_BYTES = 32L * 1024 * 1024;

    // 상한은 POI 가 여는 part 에만 건다 — pivotCache·embeddings·media 는 열지 않으니 커도 읽는다. POI 는 이 part 들을
    // 이름이 아니라 타입으로 찾으므로 상한도 타입으로 건다. 이름으로 걸면 다른 자리로 옮겨 피한다.
    private static final Set<String> OPENED_TYPES = Stream.of(
            XSSFRelation.SHARED_STRINGS.getContentType(),
            XSSFRelation.STYLES.getContentType(),
            XSSFRelation.THEME.getContentType(),
            XSSFRelation.WORKBOOK.getContentType(),
            XSSFRelation.MACROS_WORKBOOK.getContentType(),
            XSSFRelation.TEMPLATE_WORKBOOK.getContentType(),
            XSSFRelation.MACRO_TEMPLATE_WORKBOOK.getContentType(),
            ContentTypes.CORE_PROPERTIES_PART,
            ContentTypes.RELATIONSHIPS_PART)
            .map(t -> t.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());

    private static final String STRINGS_TYPE = XSSFRelation.SHARED_STRINGS.getContentType().toLowerCase(Locale.ROOT);

    private static final String CONTENT_TYPES_PART = "[Content_Types].xml";

    /** @throws IllegalArgumentException POI 가 여는 part 가 풀린 크기 상한을 넘는다 — 사유는 agent 에 그대로 간다 */
    public static void forEachSheet(Path xlsx, SheetVisitor visitor) throws IOException {
        forEachSheet(xlsx, visitor, MAX_PART_BYTES);
    }

    static void forEachSheet(Path xlsx, SheetVisitor visitor, long partBytes) throws IOException {
        ZipBombGuard.apply();
        checkPartSizes(xlsx, partBytes);
        try (OPCPackage pkg = OPCPackage.open(xlsx.toFile(), PackageAccess.READ)) {
            XSSFReader reader = new XSSFReader(pkg);
            // XSSFReader 기본값은 shared strings 를 XmlBeans DOM 으로 펼친다. 후리가나는 셀 값이 아니다 — inline 문자열과 같게.
            SharedStrings strings = new ReadOnlySharedStringsTable(pkg, false);
            StylesTable styles = reader.getStylesTable();
            XSSFReader.SheetIterator it = (XSSFReader.SheetIterator) reader.getSheetsData();
            while (it.hasNext()) {
                try (InputStream sheet = it.next()) {
                    String name = it.getSheetName();
                    visitor.visit(name, consumer -> parse(sheet, strings, styles, consumer));
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("xlsx 읽기 실패: " + e.getMessage(), e);
        }
    }

    /** @throws IllegalArgumentException POI 가 여는 part 가 풀린 크기 상한을 넘는다 */
    static void checkPartSizes(Path xlsx) throws IOException {
        checkPartSizes(xlsx, MAX_PART_BYTES);
    }

    /**
     * {@link #checkPartSizes(Path)} 인데 shared strings 는 넘어도 된다 — 부르는 쪽이 통째로 쥐지 않을 때만 쓴다.
     *
     * @return shared strings 가 상한을 넘는다
     */
    static boolean stringsPastLimit(Path xlsx) throws IOException {
        return checkPartSizes(xlsx, MAX_PART_BYTES, true);
    }

    // POI 가 여는 것과 같은 central directory 로 잰다 — local header 로 재면 둘이 다른 zip 에서 엇갈린다.
    private static void checkPartSizes(Path xlsx, long partBytes) throws IOException {
        checkPartSizes(xlsx, partBytes, false);
    }

    private static boolean checkPartSizes(Path xlsx, long partBytes, boolean stringsMayPass) throws IOException {
        boolean stringsPast = false;
        byte[] buffer = new byte[64 * 1024];
        try (ZipSecureFile zip = new ZipSecureFile(xlsx.toFile())) {
            ZipArchiveEntry typesEntry = zip.getEntry(CONTENT_TYPES_PART);
            if (typesEntry == null) {
                return false; // POI 가 열지 못한다고 판정한다
            }
            checkPartSize(zip, typesEntry, partBytes, buffer);
            PartTypes types = PartTypes.read(zip, typesEntry);
            for (Enumeration<ZipArchiveEntry> entries = zip.getEntries(); entries.hasMoreElements(); ) {
                ZipArchiveEntry entry = entries.nextElement();
                String name = entry.getName();
                // rels 는 POI 가 타입이 아니라 이름(_rels/*.rels)으로 알아본다
                if (!entry.isDirectory()
                        && (name.toLowerCase(Locale.ROOT).endsWith(".rels") || OPENED_TYPES.contains(types.of(name)))) {
                    if (stringsMayPass && STRINGS_TYPE.equals(types.of(name))) {
                        stringsPast |= inflatesPast(zip, entry, partBytes, buffer);
                    } else {
                        checkPartSize(zip, entry, partBytes, buffer);
                    }
                }
            }
        }
        return stringsPast;
    }

    private static void checkPartSize(ZipSecureFile zip, ZipArchiveEntry entry, long partBytes, byte[] buffer)
            throws IOException {
        if (inflatesPast(zip, entry, partBytes, buffer)) {
            throw new IllegalArgumentException("xlsx part '" + entry.getName() + "' inflates past " + partBytes
                    + " bytes — not read; split the file and upload the parts");
        }
    }

    private static boolean inflatesPast(ZipSecureFile zip, ZipArchiveEntry entry, long partBytes, byte[] buffer)
            throws IOException {
        long size = 0;
        try (InputStream in = zip.getInputStream(entry)) {
            for (int n = in.read(buffer); n >= 0 && size <= partBytes; n = in.read(buffer)) {
                size += n;
            }
        }
        return size > partBytes;
    }

    /** POI 와 같은 규칙으로 정한 part 타입 — Override 가 먼저, 없으면 확장자 Default. 이름·확장자·타입은 소문자로 비교한다. */
    private static final class PartTypes extends DefaultHandler {

        private final Map<String, String> overrides = new HashMap<>();
        private final Map<String, String> defaults = new HashMap<>();

        static PartTypes read(ZipSecureFile zip, ZipArchiveEntry entry) throws IOException {
            PartTypes types = new PartTypes();
            try (InputStream in = zip.getInputStream(entry)) {
                XMLReader xr = SafeXml.saxParserFactory().newSAXParser().getXMLReader();
                xr.setContentHandler(types);
                xr.parse(new InputSource(in));
            } catch (SAXException | ParserConfigurationException e) {
                throw new IllegalStateException("xlsx 읽기 실패: " + e.getMessage(), e);
            }
            return types;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attrs) {
            String type = attrs.getValue("ContentType");
            if (type == null) {
                return;
            }
            if ("Override".equals(localName) && attrs.getValue("PartName") != null) {
                overrides.put(attrs.getValue("PartName").toLowerCase(Locale.ROOT), normalize(type));
            } else if ("Default".equals(localName) && attrs.getValue("Extension") != null) {
                defaults.put(attrs.getValue("Extension").toLowerCase(Locale.ROOT), normalize(type));
            }
        }

        String of(String entryName) {
            String name = "/" + entryName.toLowerCase(Locale.ROOT);
            String type = overrides.get(name);
            if (type != null) {
                return type;
            }
            int dot = name.lastIndexOf('.');
            return dot < 0 ? null : defaults.get(name.substring(dot + 1));
        }

        // 매개변수(;charset=…)·대소문자가 달라도 상한 쪽으로 센다 — 더 넓게 재는 건 안전하다.
        private static String normalize(String type) {
            int semi = type.indexOf(';');
            return (semi < 0 ? type : type.substring(0, semi)).trim().toLowerCase(Locale.ROOT);
        }
    }

    private static void parse(InputStream sheet, SharedStrings strings, StylesTable styles,
            NumberedRowConsumer consumer) throws IOException {
        try {
            SAXParser parser = SafeXml.saxParserFactory().newSAXParser();
            XMLReader xr = parser.getXMLReader();
            xr.setContentHandler(new SheetHandler(strings, styles, consumer));
            xr.parse(new InputSource(sheet));
        } catch (SAXException e) {
            // 소비자가 던진 IOException 은 SAX 를 그대로 통과할 수 없어 감싸 왔다 — 여기서 되돌린다.
            if (e.getException() instanceof IOException io) {
                throw io;
            }
            throw new IllegalStateException("xlsx 시트 파싱 실패: " + e.getMessage(), e);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("xlsx SAX 파서 생성 실패", e);
        }
    }

    private static final class SheetHandler extends DefaultHandler {

        private final SharedStrings strings;
        private final StylesTable styles;
        private final NumberedRowConsumer consumer;
        private long rowNumber;
        private final DataFormatter formatter = new DataFormatter();

        private final List<String> values = new ArrayList<>();
        private final StringBuilder text = new StringBuilder();

        private String cellType;
        private int cellStyle = -1;
        private int cellColumn = -1;
        private boolean inValue;
        private boolean inInlineText;
        private boolean inInlineRun;
        private boolean inPhonetic;

        SheetHandler(SharedStrings strings, StylesTable styles, NumberedRowConsumer consumer) {
            this.strings = strings;
            this.styles = styles;
            this.consumer = consumer;
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attrs) {
            switch (qName) {
                case "row" -> {
                    values.clear();
                    String r = attrs.getValue("r");
                    rowNumber = r == null ? rowNumber + 1 : Long.parseLong(r);
                }
                case "c" -> {
                    cellType = attrs.getValue("t");
                    String s = attrs.getValue("s");
                    cellStyle = s == null ? -1 : Integer.parseInt(s);
                    String ref = attrs.getValue("r");
                    cellColumn = ref == null ? values.size() : new CellReference(ref).getCol();
                    text.setLength(0);
                }
                case "v" -> {
                    inValue = true;
                    text.setLength(0);
                }
                // 서식 run 이 여럿이면 <t> 도 여럿 — 이어 붙인다. 후리가나(<rPh>)의 <t> 는 셀 값이 아니다.
                case "t" -> inInlineRun = inInlineText && !inPhonetic;
                case "rPh" -> inPhonetic = true;
                case "is" -> {
                    inInlineText = true;
                    text.setLength(0);
                }
                default -> {
                    // 나머지 요소는 값에 기여하지 않는다
                }
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (inValue || inInlineRun) {
                text.append(ch, start, length);
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) throws SAXException {
            switch (qName) {
                case "v" -> inValue = false;
                case "t" -> inInlineRun = false;
                case "rPh" -> inPhonetic = false;
                case "is" -> inInlineText = false;
                case "c" -> emitCell();
                case "row" -> emitRow();
                default -> {
                    // no-op
                }
            }
        }

        private void emitRow() throws SAXException {
            try {
                consumer.accept(rowNumber, List.copyOf(values));
            } catch (IOException e) {
                throw new SAXException(e);
            }
        }

        private void emitCell() {
            String raw = text.toString();
            String value;
            if ("s".equals(cellType)) {
                value = raw.isEmpty() ? "" : strings.getItemAt(Integer.parseInt(raw)).getString();
            } else if ("inlineStr".equals(cellType)) {
                value = raw;
            } else if ("str".equals(cellType)) {
                value = raw;                          // 수식의 문자열 결과
            } else if ("b".equals(cellType)) {
                value = "1".equals(raw) ? "TRUE" : "FALSE";
            } else if ("e".equals(cellType)) {
                value = "";                           // 셀 오류(#N/A 등)는 빈 값
            } else {
                value = formatNumeric(raw);
            }
            padTo(cellColumn);
            values.add(value);
        }

        /** 날짜 서식이 걸린 수치는 사람이 읽는 표기로 — 안 그러면 45292 같은 serial 이 agent 에 그대로 간다. */
        private String formatNumeric(String raw) {
            if (raw.isEmpty()) {
                return "";
            }
            if (cellStyle >= 0 && styles != null) {
                try {
                    XSSFCellStyle style = styles.getStyleAt(cellStyle);
                    short fmtId = style.getDataFormat();
                    String fmt = style.getDataFormatString();
                    if (DateUtil.isADateFormat(fmtId, fmt)) {
                        return formatter.formatRawCellContents(Double.parseDouble(raw), fmtId, fmt);
                    }
                } catch (RuntimeException ignore) {
                    // 서식을 못 읽으면 원값 그대로 — 조용히 빈 값으로 만들지는 않는다
                }
            }
            return raw;
        }

        private void padTo(int column) {
            while (values.size() < column) {
                values.add("");
            }
        }
    }
}
