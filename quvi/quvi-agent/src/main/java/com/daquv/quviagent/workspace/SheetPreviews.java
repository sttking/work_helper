package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.ParserConfigurationException;

import org.apache.poi.hssf.usermodel.HSSFCellStyle;
import org.apache.poi.hssf.usermodel.HSSFFont;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hssf.util.HSSFColor;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.RichTextString;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFRelation;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import com.daquv.quviagent.workspace.fileextract.SafeXml;
import com.daquv.quviagent.workspace.fileextract.ZipBombGuard;

/**
 * 엑셀 파일을 사람이 볼 표로 읽는다 — 보이는 시트마다 왼쪽 위의 {@value #MAX_ROWS}행·{@value #MAX_COLUMNS}열.
 *
 * <p>{@link XlsxSheets} 와 따로인 것은 읽는 이가 달라서다: 저쪽은 모델에게 원값을, 여기는 사람에게 서식이 걸린 글자와 색·병합을
 * 준다. 수식은 저장된 값을 보이고 여기서 계산하지 않는다 — 남이 쓴 식을 이 JVM 이 돌리지 않는다.
 */
final class SheetPreviews {

    static final int MAX_ROWS = 1000;
    static final int MAX_COLUMNS = 100;
    static final int MAX_SHEETS = 50;
    private static final int MAX_CELL_CHARS = 2000;
    // 화면으로 가는 JSON 과 이 JVM 의 힙을 함께 묶는다. 시트마다가 아니라 파일 하나에서 센다.
    private static final long MAX_CHARS = 8_000_000;
    private static final int MAX_MERGES = 2000;
    private static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    private final Map<FilePreview.Style, Integer> styles = new LinkedHashMap<>();
    private final DataFormatter formatter = new DataFormatter();
    private long chars;

    private SheetPreviews() {
    }

    /** @throws IllegalArgumentException 풀린 part 가 상한을 넘는다 */
    static FilePreview.Sheets xlsx(Path file) throws IOException {
        ZipBombGuard.apply();
        return new SheetPreviews().readXlsx(file, XlsxSheets.stringsPastLimit(file));
    }

    static FilePreview.Sheets xls(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file); HSSFWorkbook book = new HSSFWorkbook(in)) {
            return new SheetPreviews().readXls(book);
        }
    }

    // ===== xlsx =====

    private record SheetRef(String name, String relation) {
    }

    /** @param manyStrings 문자열 표를 통째로 쥐기에 크다 — 시트를 한 번 더 읽어 보이는 칸의 것만 고른다 */
    private FilePreview.Sheets readXlsx(Path file, boolean manyStrings) throws IOException {
        List<FilePreview.Sheet> sheets = new ArrayList<>();
        try (OPCPackage pkg = OPCPackage.open(file.toFile(), PackageAccess.READ)) {
            XSSFReader reader = new XSSFReader(pkg);
            StylesTable table = reader.getStylesTable();
            WorkbookHandler book = new WorkbookHandler();
            try (InputStream in = reader.getWorkbookData()) {
                parse(in, book);
            }
            List<SheetRef> shown = book.sheets.subList(0, Math.min(MAX_SHEETS, book.sheets.size()));
            SharedStrings strings;
            if (manyStrings) {
                Set<Integer> wanted = new HashSet<>();
                // 칸을 세는 상한이 두 번 세지 않게 따로 읽는다.
                SheetPreviews first = new SheetPreviews();
                for (SheetRef ref : shown) {
                    try (InputStream in = reader.getSheet(ref.relation())) {
                        parse(in, first.new SheetHandler(new WantedStrings(wanted), table, book.date1904));
                    }
                }
                strings = SomeStrings.read(pkg, wanted);
            } else {
                strings = new ReadOnlySharedStringsTable(pkg, false);
            }
            for (SheetRef ref : shown) {
                SheetHandler handler = new SheetHandler(strings, table, book.date1904);
                try (InputStream in = reader.getSheet(ref.relation())) {
                    parse(in, handler);
                }
                sheets.add(handler.sheet(ref.name()));
            }
        } catch (OpenXML4JException | SAXException | ParserConfigurationException e) {
            throw new IOException("the workbook could not be read: " + e.getMessage(), e);
        }
        return new FilePreview.Sheets(sheets, List.copyOf(styles.keySet()));
    }

    /** 물은 자리를 적어 둔다. */
    private record WantedStrings(Set<Integer> wanted) implements SharedStrings {
        private static final RichTextString NONE = new XSSFRichTextString("");

        @Override
        public RichTextString getItemAt(int at) {
            wanted.add(at);
            return NONE;
        }

        @Override
        public int getCount() {
            return 0;
        }

        @Override
        public int getUniqueCount() {
            return 0;
        }
    }

    /** 문자열 표에서 고른 자리의 것만 — 칸에 보이는 길이까지, 모두 더해 {@link #MAX_CHARS} 까지 쥔다. */
    private static final class SomeStrings extends DefaultHandler implements SharedStrings {
        private final Set<Integer> wanted;
        private final Map<Integer, String> kept = new HashMap<>();
        private final StringBuilder text = new StringBuilder();
        private long held;
        private int at = -1;
        private boolean inText;
        private boolean inPhonetic;

        private SomeStrings(Set<Integer> wanted) {
            this.wanted = wanted;
        }

        static SomeStrings read(OPCPackage pkg, Set<Integer> wanted)
                throws IOException, SAXException, ParserConfigurationException {
            SomeStrings strings = new SomeStrings(wanted);
            for (PackagePart part : pkg.getPartsByContentType(XSSFRelation.SHARED_STRINGS.getContentType())) {
                try (InputStream in = part.getInputStream()) {
                    parse(in, strings);
                }
                break;
            }
            return strings;
        }

        @Override
        public void startElement(String uri, String name, String qName, Attributes a) {
            switch (name) {
                case "si" -> {
                    at++;
                    text.setLength(0);
                }
                case "t" -> inText = !inPhonetic && wanted.contains(at);
                case "rPh" -> inPhonetic = true;
                default -> {
                    // 서식 run 은 글만 읽는다
                }
            }
        }

        @Override
        public void characters(char[] chars, int start, int length) {
            // 상한보다 한 자 더 — 칸이 잘렸다는 표시를 그리는 쪽이 붙인다.
            if (inText && text.length() <= MAX_CELL_CHARS) {
                text.append(chars, start, Math.min(length, MAX_CELL_CHARS + 1 - text.length()));
            }
        }

        @Override
        public void endElement(String uri, String name, String qName) {
            switch (name) {
                case "t" -> inText = false;
                case "rPh" -> inPhonetic = false;
                case "si" -> {
                    if (wanted.contains(at) && held + text.length() <= MAX_CHARS) {
                        kept.put(at, text.toString());
                        held += text.length();
                    }
                }
                default -> {
                    // no-op
                }
            }
        }

        @Override
        public RichTextString getItemAt(int index) {
            return new XSSFRichTextString(kept.getOrDefault(index, ""));
        }

        @Override
        public int getCount() {
            return kept.size();
        }

        @Override
        public int getUniqueCount() {
            return kept.size();
        }
    }

    private static void parse(InputStream in, DefaultHandler handler)
            throws IOException, SAXException, ParserConfigurationException {
        XMLReader xml = SafeXml.saxParserFactory().newSAXParser().getXMLReader();
        xml.setContentHandler(handler);
        xml.parse(new InputSource(in));
    }

    private static boolean yes(String value) {
        return "1".equals(value) || "true".equals(value);
    }

    /** 숨긴 시트는 엑셀에서도 보이지 않는다 — 뺀다. */
    private static final class WorkbookHandler extends DefaultHandler {
        private final List<SheetRef> sheets = new ArrayList<>();
        private boolean date1904;

        @Override
        public void startElement(String uri, String name, String qName, Attributes a) {
            if ("workbookPr".equals(name)) {
                date1904 = yes(a.getValue("date1904"));
            } else if ("sheet".equals(name) && (a.getValue("state") == null || "visible".equals(a.getValue("state")))) {
                String relation = a.getValue(RELATIONSHIPS, "id");
                if (relation != null) {
                    sheets.add(new SheetRef(a.getValue("name"), relation));
                }
            }
        }
    }

    private final class SheetHandler extends DefaultHandler {
        private final SharedStrings strings;
        private final StylesTable table;
        private final boolean date1904;
        private final Map<Integer, Integer> known = new HashMap<>();
        private final Grid grid = new Grid();

        private int row;
        private int column;
        private String type;
        private int styleAt;
        private final StringBuilder value = new StringBuilder();
        private final StringBuilder formula = new StringBuilder();
        private boolean inValue;
        private boolean inFormula;
        private boolean hasFormula;
        private boolean hasValue;
        private boolean inInline;
        private boolean inPhonetic;

        SheetHandler(SharedStrings strings, StylesTable table, boolean date1904) {
            this.strings = strings;
            this.table = table;
            this.date1904 = date1904;
        }

        FilePreview.Sheet sheet(String name) {
            return grid.sheet(name);
        }

        @Override
        public void startElement(String uri, String name, String qName, Attributes a) {
            switch (name) {
                case "col" -> {
                    int first = Math.max(1, Integer.parseInt(a.getValue("min"))) - 1;
                    int last = Math.min(Integer.parseInt(a.getValue("max")), MAX_COLUMNS) - 1;
                    Double width = a.getValue("width") == null ? null : Double.valueOf(a.getValue("width"));
                    boolean hidden = yes(a.getValue("hidden"));
                    for (int c = first; c <= last; c++) {
                        grid.column(c, width, hidden);
                    }
                }
                case "row" -> {
                    String r = a.getValue("r");
                    row = r == null ? row + 1 : Integer.parseInt(r);
                    column = -1;
                    grid.startRow(row, yes(a.getValue("hidden")));
                }
                case "c" -> {
                    String ref = a.getValue("r");
                    column = ref == null ? column + 1 : new CellReference(ref).getCol();
                    type = a.getValue("t");
                    String s = a.getValue("s");
                    styleAt = s == null ? 0 : Integer.parseInt(s);
                    value.setLength(0);
                    formula.setLength(0);
                    hasFormula = false;
                    hasValue = false;
                }
                case "v" -> {
                    inValue = true;
                    hasValue = true;
                }
                case "f" -> {
                    inFormula = true;
                    hasFormula = true;
                }
                case "is" -> {
                    inInline = true;
                    hasValue = true;
                }
                // 서식 run 이 여럿이면 <t> 도 여럿이라 이어 붙는다. 후리가나(<rPh>)의 <t> 는 셀 값이 아니다.
                case "t" -> inValue = inInline && !inPhonetic;
                case "rPh" -> inPhonetic = true;
                case "mergeCell" -> grid.merge(CellRangeAddress.valueOf(a.getValue("ref")));
                case "drawing" -> grid.drawings = true;
                default -> {
                    // 나머지 요소는 보이는 것에 기여하지 않는다
                }
            }
        }

        @Override
        public void characters(char[] text, int start, int length) {
            if (inValue) {
                value.append(text, start, length);
            } else if (inFormula) {
                formula.append(text, start, Math.min(length, Math.max(0, MAX_CELL_CHARS - formula.length())));
            }
        }

        @Override
        public void endElement(String uri, String name, String qName) {
            switch (name) {
                case "v", "t" -> inValue = false;
                case "f" -> inFormula = false;
                case "is" -> inInline = false;
                case "rPh" -> inPhonetic = false;
                case "c" -> cell();
                default -> {
                    // no-op
                }
            }
        }

        private void cell() {
            if (!grid.within(column)) {
                grid.more |= hasValue || hasFormula;
                return;
            }
            String raw = value.toString();
            boolean number = false;
            String text;
            if (hasFormula && (!hasValue || raw.isEmpty() && !"str".equals(type))) {
                // 공유 수식의 뒤 칸은 식을 싣지 않는다.
                text = formula.isEmpty() ? "=" : "=" + formula;
                grid.formulas = true;
            } else if (raw.isEmpty()) {
                text = "";
            } else if ("s".equals(type)) {
                text = strings.getItemAt(Integer.parseInt(raw)).getString();
            } else if ("b".equals(type)) {
                text = "1".equals(raw) ? "TRUE" : "FALSE";
            } else if (type == null || "n".equals(type)) {
                number = true;
                text = number(raw);
            } else {
                text = raw;
            }
            Integer style = known.get(number ? ~styleAt : styleAt);
            if (style == null) {
                style = styleAt(number);
                known.put(number ? ~styleAt : styleAt, style);
            }
            grid.cell(column, text, style);
        }

        private String number(String raw) {
            XSSFCellStyle style = table.getStyleAt(styleAt);
            try {
                String format = style == null ? "General" : style.getDataFormatString();
                return SheetPreviews.this.number(Double.parseDouble(raw), style == null ? 0 : style.getDataFormat(), format, date1904);
            } catch (RuntimeException e) {
                // 풀지 못하는 서식 — 빈 칸으로 만들지 않고 저장된 값을 보인다.
                return raw;
            }
        }

        private int styleAt(boolean number) {
            XSSFCellStyle s = table.getStyleAt(styleAt);
            if (s == null) {
                return -1;
            }
            return style(s, s.getFont(), number, rgb(s.getFont().getXSSFColor()),
                    s.getFillPattern() == FillPatternType.SOLID_FOREGROUND ? rgb(s.getFillForegroundXSSFColor()) : null);
        }
    }

    private static String rgb(XSSFColor color) {
        if (color == null || color.isAuto()) {
            return null;
        }
        // 번호로 적은 색(옛 팔레트)은 앞의 것이 모른다.
        byte[] rgb = color.getRGBWithTint() == null ? color.getRGB() : color.getRGBWithTint();
        return rgb == null || rgb.length != 3 ? null : String.format("#%02x%02x%02x", rgb[0], rgb[1], rgb[2]);
    }

    // ===== xls =====

    private FilePreview.Sheets readXls(HSSFWorkbook book) {
        boolean date1904 = book.getInternalWorkbook().isUsing1904DateWindowing();
        List<FilePreview.Sheet> sheets = new ArrayList<>();
        for (int i = 0; i < book.getNumberOfSheets() && sheets.size() < MAX_SHEETS; i++) {
            if (book.isSheetHidden(i) || book.isSheetVeryHidden(i)) {
                continue;
            }
            Sheet sheet = book.getSheetAt(i);
            Grid grid = new Grid();
            int columns = 0;
            for (Row row : sheet) {
                grid.startRow(row.getRowNum() + 1, row.getZeroHeight());
                for (Cell cell : row) {
                    if (!grid.within(cell.getColumnIndex())) {
                        grid.more |= cell.getCellType() != CellType.BLANK;
                        continue;
                    }
                    columns = Math.max(columns, cell.getColumnIndex() + 1);
                    HSSFCellStyle s = (HSSFCellStyle) cell.getCellStyle();
                    HSSFFont font = s.getFont(book);
                    CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
                    grid.cell(cell.getColumnIndex(), text(cell, type, date1904), style(s, font, type == CellType.NUMERIC,
                            rgb(font.getHSSFColor(book)), s.getFillPattern() == FillPatternType.SOLID_FOREGROUND
                                    ? rgb(s.getFillForegroundColorColor()) : null));
                }
            }
            for (int c = 0; c < columns; c++) {
                grid.column(c, sheet.getColumnWidth(c) / 256d, sheet.isColumnHidden(c));
            }
            sheet.getMergedRegions().forEach(grid::merge);
            grid.drawings = sheet.getDrawingPatriarch() != null && sheet.getDrawingPatriarch().iterator().hasNext();
            sheets.add(grid.sheet(sheet.getSheetName()));
        }
        return new FilePreview.Sheets(sheets, List.copyOf(styles.keySet()));
    }

    private String text(Cell cell, CellType type, boolean date1904) {
        return switch (type) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> number(cell.getNumericCellValue(), cell.getCellStyle().getDataFormat(),
                    cell.getCellStyle().getDataFormatString(), date1904);
            case BOOLEAN -> cell.getBooleanCellValue() ? "TRUE" : "FALSE";
            case ERROR -> FormulaError.forInt(cell.getErrorCellValue()).getString();
            default -> "";
        };
    }

    private static String rgb(HSSFColor color) {
        if (color == null || color.getIndex() == HSSFColor.HSSFColorPredefined.AUTOMATIC.getIndex()) {
            return null;
        }
        short[] rgb = color.getTriplet();
        return String.format("#%02x%02x%02x", rgb[0], rgb[1], rgb[2]);
    }

    // ===== 공통 =====

    private String number(double value, int formatNumber, String format, boolean date1904) {
        String date = SheetDates.text(value, formatNumber, format, date1904);
        if (date != null) {
            return date;
        }
        try {
            return formatter.formatRawCellContents(value, formatNumber, format == null ? "General" : format, date1904);
        } catch (RuntimeException e) {
            // 풀지 못하는 서식 — 시트를 통째로 못 보게 하지 않고 저장된 값을 보인다.
            return String.valueOf(value);
        }
    }

    /** @return 모양이 없으면 -1 */
    private int style(CellStyle s, Font font, boolean number, String color, String fill) {
        HorizontalAlignment set = s.getAlignment();
        String align = switch (set) {
            case CENTER, CENTER_SELECTION, DISTRIBUTED -> "center";
            case RIGHT -> "right";
            case LEFT, JUSTIFY, FILL -> null;
            case GENERAL -> number ? "right" : null;
        };
        FilePreview.Style style = new FilePreview.Style(font.getBold(), font.getItalic(), font.getUnderline() != Font.U_NONE,
                font.getStrikeout(), s.getWrapText(), align, "#000000".equals(color) ? null : color, fill);
        if (FilePreview.Style.PLAIN.equals(style)) {
            return -1;
        }
        Integer at = styles.putIfAbsent(style, styles.size());
        return at == null ? styles.size() - 1 : at;
    }

    /** 시트 하나를 모으는 자리. 파일이 같은 행·열을 몇 번이고 적을 수 있어, 담는 수는 파일이 적은 번호가 아니라 여기서 센다. */
    private final class Grid {
        private final List<FilePreview.Column> columns = new ArrayList<>();
        private final List<FilePreview.Row> rows = new ArrayList<>();
        private final List<int[]> merges = new ArrayList<>();
        private boolean more;
        private boolean drawings;
        private boolean formulas;
        private final BitSet known = new BitSet(MAX_COLUMNS);
        private boolean inRow;

        void column(int at, Double width, boolean hidden) {
            if (!known.get(at)) {
                known.set(at);
                columns.add(new FilePreview.Column(at, width, hidden));
            }
        }

        void startRow(int n, boolean hidden) {
            inRow = n >= 1 && n <= MAX_ROWS && rows.size() < MAX_ROWS;
            if (inRow) {
                rows.add(new FilePreview.Row(n, hidden, new ArrayList<>()));
            }
        }

        /** 지금의 행과 이 열이 보이는 범위 안인가. */
        boolean within(int column) {
            return inRow && column >= 0 && column < MAX_COLUMNS && chars < MAX_CHARS;
        }

        void cell(int column, String text, int style) {
            boolean filled = style >= 0;
            if (text.isEmpty() && !filled) {
                return;
            }
            String shown = text.length() > MAX_CELL_CHARS ? text.substring(0, MAX_CELL_CHARS) + "…" : text;
            // 빈 칸도 JSON 의 자리를 차지한다.
            chars += shown.length() + 20;
            rows.get(rows.size() - 1).cells().add(new FilePreview.Cell(column, shown, filled ? style : null));
        }

        void merge(CellRangeAddress range) {
            if (range.getFirstRow() < MAX_ROWS && range.getFirstColumn() < MAX_COLUMNS && merges.size() < MAX_MERGES) {
                merges.add(new int[] {range.getFirstRow() + 1, range.getFirstColumn(),
                        Math.min(range.getLastRow(), MAX_ROWS - 1) - range.getFirstRow() + 1,
                        Math.min(range.getLastColumn(), MAX_COLUMNS - 1) - range.getFirstColumn() + 1});
            }
        }

        FilePreview.Sheet sheet(String name) {
            rows.removeIf(r -> r.cells().isEmpty() && !r.hidden());
            return new FilePreview.Sheet(name, columns, rows, merges, more, drawings, formulas);
        }
    }
}
