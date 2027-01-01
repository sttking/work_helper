package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.workspace.fileextract.ExtractResult;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * 올린 문서·표를 셸이 읽는 글로 뽑아 원본 옆에 둔다 — pdf·docx·pptx·hwp·hwpx 는 {@code 이름.md}, xlsx·xls 는 시트마다
 * {@code 이름.시트.csv}. 뽑은 글은 원본처럼 읽기만 된다.
 *
 * <p>csv 의 줄 번호가 시트의 행 번호, 칸 순서가 열 순서다 — 빈 행·빈 칸도 자리를 지킨다. 양식(WriteFile template)의
 * 셀 주소를 이 파일에서 그대로 읽게 하려는 것이다.
 *
 * <p>무엇을 어느 원본에서 뽑았는지는 session 맨 위의 기록 파일({@value SessionWorkspaceService#EXTRACTS})에 둔다 — 크기·수정
 * 시각이 같은 원본은 다시 뽑지 않고, 같은 이름의 원본이 새로 올라오면 다시 뽑는다. 사람이 올린 파일이 뽑을 이름을 이미
 * 차지했으면 덮지 않는다.
 */
@Component
public class WorkspaceExtracts {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceExtracts.class);

    // 셸이 한 명령에 다루는 양과 같은 자리 — 이보다 큰 글은 뽑아도 어느 명령도 끝까지 읽지 못한다.
    static final int MAX_CHARS = 20_000_000;
    private static final long MB = 1024L * 1024;
    // 첨부에는 크기의 상한이 없을 수 있다 — 이보다 크면 뽑지 않고 까닭을 알린다. 한글 문서를 화면에서 여는 상한과 같다.
    static final long MAX_DOCUMENT_BYTES = 50 * MB;
    private static final long ONE_AT_A_TIME_BYTES = 10 * MB;
    private static final Set<String> DOCUMENTS = Set.of("pdf", "docx", "pptx", "hwp", "hwpx");
    private static final Set<String> SHEETS = Set.of("xlsx", "xls");
    private static final Set<String> MAILS = Set.of("eml", "msg");
    // 메일에 붙은 메일과 문서도 뽑는다 — 꼬리에 꼬리를 문 메일은 여기서 그친다.
    private static final int MAX_ROUNDS = 4;
    // 파일 이름은 255 바이트까지다 — 붙은 파일의 이름 뒤에는 겹칠 때의 번호와 뽑은 글의 .md 가 더 붙는다.
    private static final int MAX_NAME_BYTES = 255 - " (1000)".length() - ".md".length();
    private static final int MAX_EXTENSION_BYTES = 16;
    private static final String NOT_TAKEN_OUT = " (not taken out)";

    private final FileTextExtractor fileTextExtractor;
    private final Object bigOnes = new Object();
    private final Map<Path, Object> locks = new ConcurrentHashMap<>();

    public WorkspaceExtracts(FileTextExtractor fileTextExtractor) {
        this.fileTextExtractor = fileTextExtractor;
    }

    /** @param name 원본의 작업 공간 이름  @param reason agent 에 그대로 가는 글 */
    public record Unreadable(String name, String reason) {}

    /**
     * 아직 뽑지 않은 원본을 뽑는다.
     *
     * @return 이번에 처음 뽑지 못한 원본 — 앞 호출에서 알린 것은 다시 싣지 않는다
     */
    public List<Unreadable> sync(SessionWorkspaceService workspace, String userId, String sessionId) throws IOException {
        Path dir = workspace.existingSessionDir(userId, sessionId);
        if (dir == null) {
            return List.of();
        }
        synchronized (locks.computeIfAbsent(dir.toAbsolutePath().normalize(), k -> new Object())) {
            Map<String, Done> done = readRecord(dir);
            List<Unreadable> out = new ArrayList<>();
            boolean changed = false;
            boolean mailOpened = true;
            for (int round = 0; mailOpened && round < MAX_ROUNDS; round++) {
                mailOpened = false;
                Set<String> cleared = new HashSet<>();
                for (Workspace.Entry e : workspace.list(userId, sessionId)) {
                    String name = e.name();
                    // 이 목록을 읽은 뒤에 지웠다 — 새 메일이 같은 이름을 다시 뒀으면 다음 차례가 뽑는다.
                    if (cleared.contains(name)) {
                        continue;
                    }
                    String ext = WorkspaceFileKinds.extensionOf(name);
                    if (name.startsWith(SessionWorkspaceService.OUTPUT_DIR + "/")
                            || !(DOCUMENTS.contains(ext) || SHEETS.contains(ext) || MAILS.contains(ext))) {
                        continue;
                    }
                    String stamp = e.sizeBytes() + ":" + e.modifiedAt().toEpochMilli();
                    Done before = done.get(name);
                    if (before != null && before.stamp().equals(stamp)) {
                        continue;
                    }
                    List<String> old = forget(done, List.of(name));
                    cleared.addAll(old);
                    Done now = extract(dir, name, ext, stamp, old);
                    done.put(name, now);
                    changed = true;
                    mailOpened |= MAILS.contains(ext) && now.made().size() > 1;
                    if (now.reason() != null) {
                        out.add(new Unreadable(name, now.reason()));
                    }
                }
            }
            if (changed) {
                writeRecord(dir, done);
            }
            return out;
        }
    }

    /** 원본에서 뽑아 낸 파일의 이름들 — 사람이 올린 것이 아니다. */
    public Set<String> made(SessionWorkspaceService workspace, String userId, String sessionId) throws IOException {
        Path dir = workspace.existingSessionDir(userId, sessionId);
        if (dir == null) {
            return Set.of();
        }
        synchronized (locks.computeIfAbsent(dir.toAbsolutePath().normalize(), k -> new Object())) {
            Set<String> out = new HashSet<>();
            readRecord(dir).values().forEach(d -> out.addAll(d.made()));
            return out;
        }
    }

    /** 이제 없는 원본(지운 zip 에서 풀렸던 것도)에서 뽑은 파일을 함께 지우고 기록에서 뺀다 — 원본 없이 뽑은 글만 남아 첨부로 세이지 않게. */
    public void forgetGone(SessionWorkspaceService workspace, String userId, String sessionId) throws IOException {
        Path dir = workspace.existingSessionDir(userId, sessionId);
        if (dir == null) {
            return;
        }
        synchronized (locks.computeIfAbsent(dir.toAbsolutePath().normalize(), k -> new Object())) {
            Map<String, Done> done = readRecord(dir);
            Set<String> standing = workspace.list(userId, sessionId).stream().map(Workspace.Entry::name)
                    .collect(Collectors.toSet());
            Set<String> gone = done.keySet().stream().filter(n -> !standing.contains(n)).collect(Collectors.toSet());
            if (gone.isEmpty()) {
                return;
            }
            for (String made : forget(done, gone)) {
                Files.deleteIfExists(dir.resolve(made));
            }
            writeRecord(dir, done);
        }
    }

    /** 원본들을 기록에서 빼고, 거기서 나온 파일의 이름을 모두 준다 — 메일에서 푼 파일은 제 뽑은 글을 따로 가져서 그것까지. */
    private static List<String> forget(Map<String, Done> done, Collection<String> names) {
        List<String> out = new ArrayList<>();
        Deque<String> left = new ArrayDeque<>(names);
        while (!left.isEmpty()) {
            Done removed = done.remove(left.pop());
            if (removed != null) {
                out.addAll(removed.made());
                left.addAll(removed.made());
            }
        }
        return out;
    }

    /** 뽑은 파일 이름들, 또는 뽑지 못한 사유 — 둘 중 하나. */
    private record Done(String stamp, List<String> made, String reason) {}

    private Done extract(Path dir, String name, String ext, String stamp, List<String> before) {
        for (String old : before) {
            try {
                Files.deleteIfExists(dir.resolve(old));
            } catch (IOException e) {
                log.debug("old extract {} not removed: {}", old, e.toString());
            }
        }
        Path source = dir.resolve(name);
        try {
            Map<String, byte[]> beside = new LinkedHashMap<>();
            Map<String, String> texts = SHEETS.contains(ext) ? sheets(source, name, ext)
                    : Map.of(name + ".md", MAILS.contains(ext) ? mail(source, name, beside) : document(source, name));
            for (String text : texts.values()) {
                if (text.length() > MAX_CHARS) {
                    return new Done(stamp, List.of(), "its text runs past the " + MAX_CHARS
                            + " characters one extract holds — ask for a smaller file or a narrower export");
                }
            }
            List<String> written = new ArrayList<>();
            List<String> failed = new ArrayList<>();
            for (Map.Entry<String, byte[]> t : beside.entrySet()) {
                try {
                    writeIfFree(dir, t.getKey(), t.getValue(), written);
                } catch (IOException e) {
                    // 붙은 것 하나 때문에 메일의 글까지 잃지 않는다.
                    log.warn("'{}' that came with a mail not written: {}", t.getKey(), e.toString());
                    Files.deleteIfExists(dir.resolve(t.getKey()));
                    failed.add(t.getKey());
                }
            }
            for (Map.Entry<String, String> t : texts.entrySet()) {
                String text = t.getValue();
                for (String file : failed) {
                    text = text.replace(" -> " + file + "\n", NOT_TAKEN_OUT + "\n");
                }
                writeIfFree(dir, t.getKey(), text.getBytes(StandardCharsets.UTF_8), written);
            }
            return new Done(stamp, written, null);
        } catch (IllegalArgumentException e) {
            return new Done(stamp, List.of(), e.getMessage());
        } catch (IOException | RuntimeException e) {
            log.warn("extract '{}' failed: {}", name, e.toString());
            return new Done(stamp, List.of(), "it could not be read (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static void writeIfFree(Path dir, String name, byte[] bytes, List<String> written) throws IOException {
        Path target = dir.resolve(name);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            // 사람이 올린 파일이 그 이름을 이미 가졌다 — 덮으면 원본이 사라진다.
            return;
        }
        SessionWorkspaceService.writeNoFollow(target, bytes);
        written.add(name);
    }

    /** @param beside 메일에 붙은 파일들이 여기 든다 — {@code <메일>.<첨부의 이름>} */
    private static String mail(Path source, String name, Map<String, byte[]> beside) throws IOException {
        requireReadable(source);
        MailFile mail = MailFile.read(source);
        StringBuilder text = new StringBuilder();
        mail.headers().forEach((header, value) -> text.append(header).append(": ").append(value).append('\n'));
        List<MailFile.Part> parts = new ArrayList<>(mail.attached());
        mail.inline().values().stream().filter(p -> !parts.contains(p)).forEach(parts::add);
        for (MailFile.Part part : parts) {
            String fitting = part.bytes() == null ? null : fitting(name, part.name().replaceAll("[\\p{Cntrl}\\p{Cs}/\\\\:*?\"<>|]", "_").strip());
            String file = fitting == null ? null : free(beside, name + "." + fitting);
            text.append("ATTACHED: ").append(part.name()).append(file == null ? NOT_TAKEN_OUT : " -> " + file).append('\n');
            if (file != null) {
                beside.put(file, part.bytes());
            }
        }
        return text.append('\n').append(mail.words()).toString();
    }

    /** 메일 곁에 둘 이름으로 줄인 것. 바깥 이름이 길어 남은 자리가 없으면 null. */
    private static String fitting(String mail, String part) {
        int room = MAX_NAME_BYTES - utf8(mail.substring(mail.lastIndexOf('/') + 1)) - 1;
        // 안의 메일에도 붙은 것이 있다 — 남은 자리의 반만 써서 그 이름이 설 자리를 남긴다.
        int most = MailFile.isMail(part) ? room / 2 : room;
        if (utf8(part) <= most) {
            return part;
        }
        int dot = part.lastIndexOf('.');
        String ext = dot < 0 || utf8(part.substring(dot)) > MAX_EXTENSION_BYTES ? "" : part.substring(dot);
        int left = most - utf8(ext);
        int end = 0;
        while (end < part.length() - ext.length()) {
            int letter = part.codePointAt(end);
            left -= utf8(Character.toString(letter));
            if (left < 0) {
                break;
            }
            end += Character.charCount(letter);
        }
        return end == 0 ? null : part.substring(0, end).strip() + ext;
    }

    private static int utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String free(Map<String, ?> taken, String name) {
        String key = name;
        int dot = name.lastIndexOf('.');
        for (int i = 2; taken.containsKey(key); i++) {
            key = name.substring(0, dot) + " (" + i + ")" + name.substring(dot);
        }
        return key;
    }

    private String document(Path source, String name) throws IOException {
        requireReadable(source);
        // 여러 턴이 큰 문서나 xls 를 함께 펼치면 메모리가 그만큼 곱해진다.
        if (Files.size(source) > ONE_AT_A_TIME_BYTES) {
            synchronized (bigOnes) {
                return textOf(source, name);
            }
        }
        return textOf(source, name);
    }

    // 통째로 메모리에 펼치는 형식만 잰다 — xlsx 는 흘려 읽는다.
    private static void requireReadable(Path source) throws IOException {
        long size = Files.size(source);
        if (size > MAX_DOCUMENT_BYTES) {
            throw new IllegalArgumentException("it is " + size / MB + " MB, and text is drawn from a document up to "
                    + MAX_DOCUMENT_BYTES / MB + " MB — where this shell runs programs, read it with them (pdftotext, doc2md, "
                    + "soffice), a part at a time");
        }
    }

    private String textOf(Path source, String name) throws IOException {
        byte[] content = Files.readAllBytes(source);
        ExtractResult result = fileTextExtractor.extract(name, content);
        // 상한에 걸린 글은 앞부분뿐이다 — 입력 칸이 있어도 통째로 거절한다.
        if (!result.extracted() && !result.noText()) {
            throw unreadable(result);
        }
        // 입력 칸의 이름과 값은 쪽의 글이 아니다 — 채우려면, 채워진 것을 읽으려면 따로 보여야 한다.
        String fields = "pdf".equals(WorkspaceFileKinds.extensionOf(name)) ? fieldsOf(content, name) : "";
        if (!fields.isEmpty()) {
            return result.text() == null || result.text().isBlank() ? fields : result.text() + "\n\n" + fields;
        }
        if (!result.extracted()) {
            throw unreadable(result);
        }
        return result.text();
    }

    private static IllegalArgumentException unreadable(ExtractResult result) {
        return new IllegalArgumentException(result.reason() == null ? "it holds no readable text" : result.reason());
    }

    private static String fieldsOf(byte[] pdf, String name) {
        try {
            return PdfForms.describe(pdf);
        } catch (IOException | RuntimeException e) {
            log.warn("form fields of '{}' not listed: {}", name, e.toString());
            return "";
        }
    }

    // 시트 이름 → csv. 같은 이름으로 접히는 시트는 번호로 비켜 둔다.
    private Map<String, String> sheets(Path source, String name, String ext) throws IOException {
        if ("xlsx".equals(ext)) {
            Map<String, String> out = new LinkedHashMap<>();
            XlsxSheets.forEachSheet(source, (sheet, feed) -> {
                CsvSheet csv = new CsvSheet();
                feed.forEachNumberedRow(csv::row);
                put(out, name, sheet, csv.text());
            });
            return out;
        }
        requireReadable(source);
        if (Files.size(source) > ONE_AT_A_TIME_BYTES) {
            synchronized (bigOnes) {
                return xlsSheets(source, name);
            }
        }
        return xlsSheets(source, name);
    }

    private static Map<String, String> xlsSheets(Path source, String name) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        try (InputStream in = Files.newInputStream(source); HSSFWorkbook wb = new HSSFWorkbook(in)) {
            DataFormatter fmt = new DataFormatter();
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                Sheet s = wb.getSheetAt(i);
                CsvSheet csv = new CsvSheet();
                for (Row r : s) {
                    List<String> values = new ArrayList<>();
                    for (int c = 0; c < Math.max(0, r.getLastCellNum()); c++) {
                        Cell cell = r.getCell(c);
                        values.add(cell == null ? "" : xlsCellText(cell, fmt));
                    }
                    csv.row(r.getRowNum() + 1L, values);
                }
                put(out, name, s.getSheetName(), csv.text());
            }
        }
        return out;
    }

    private static void put(Map<String, String> out, String name, String sheet, String text) {
        String base = name + "." + sheet.replaceAll("[\\p{Cntrl}/\\\\:*?\"<>|]", "_").strip();
        String key = base + ".csv";
        for (int i = 2; out.containsKey(key); i++) {
            key = base + " (" + i + ").csv";
        }
        out.put(key, text);
    }

    /** 행 번호가 줄 번호가 되게 빈 행을 채워 쓴다. */
    private static final class CsvSheet {
        private final StringBuilder text = new StringBuilder();
        private long lines;

        void row(long rowNumber, List<String> values) {
            // 넘친 뒤로는 쌓지 않는다 — 길이만 넘었음을 알리면 된다.
            if (text.length() > MAX_CHARS) return;
            for (; lines < rowNumber - 1; lines++) text.append('\n');
            int last = values.size();
            while (last > 0 && (values.get(last - 1) == null || values.get(last - 1).isEmpty())) last--;
            for (int i = 0; i < last; i++) {
                if (i > 0) text.append(',');
                text.append(quoted(values.get(i) == null ? "" : values.get(i)));
            }
            text.append('\n');
            lines++;
        }

        String text() {
            return text.toString();
        }

        private static String quoted(String v) {
            boolean needs = v.indexOf(',') >= 0 || v.indexOf('"') >= 0 || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0;
            return needs ? '"' + v.replace("\"", "\"\"") + '"' : v;
        }
    }

    // 수식 셀은 저장된 결과값을 읽는다 — xlsx 가 <v> 를 읽는 것과 같은 값을 준다. 평가기를 붙이면 계산을 다시 하다 못 푸는 함수에서 막힌다.
    private static String xlsCellText(Cell cell, DataFormatter fmt) {
        if (cell.getCellType() != CellType.FORMULA) return fmt.formatCellValue(cell);
        return switch (cell.getCachedFormulaResultType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> fmt.formatRawCellContents(cell.getNumericCellValue(),
                    cell.getCellStyle().getDataFormat(), cell.getCellStyle().getDataFormatString());
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case ERROR -> FormulaError.forInt(cell.getErrorCellValue()).getString();
            default -> "";
        };
    }

    // 한 줄에 원본 하나: 이름 \t 크기:수정시각 \t (ok \t 뽑은 이름…) 또는 (fail \t 사유). 이름에는 제어 문자가 없다.
    private static Map<String, Done> readRecord(Path dir) throws IOException {
        Map<String, Done> out = new LinkedHashMap<>();
        Path file = dir.resolve(SessionWorkspaceService.EXTRACTS);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return out;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] f = line.split("\t", -1);
            if (f.length < 3) continue;
            boolean ok = "ok".equals(f[2]);
            List<String> made = ok ? List.of(f).subList(3, f.length) : List.of();
            out.put(f[0], new Done(f[1], made, ok ? null : (f.length > 3 ? f[3] : "")));
        }
        return out;
    }

    private static void writeRecord(Path dir, Map<String, Done> done) throws IOException {
        StringBuilder sb = new StringBuilder();
        done.forEach((name, d) -> {
            sb.append(name).append('\t').append(d.stamp()).append('\t');
            if (d.reason() == null) {
                sb.append("ok");
                d.made().forEach(m -> sb.append('\t').append(m));
            } else {
                sb.append("fail\t").append(d.reason().replaceAll("[\\t\\r\\n]", " "));
            }
            sb.append('\n');
        });
        SessionWorkspaceService.writeNoFollow(dir.resolve(SessionWorkspaceService.EXTRACTS),
                sb.toString().getBytes(StandardCharsets.UTF_8));
    }
}
