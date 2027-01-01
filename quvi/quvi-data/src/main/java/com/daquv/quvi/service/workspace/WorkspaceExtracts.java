package com.daquv.quvi.service.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Component;

import com.daquv.quvi.fileextract.ExtractResult;
import com.daquv.quvi.fileextract.FileTextExtractor;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 올린 문서·표를 셸이 읽는 글로 뽑아 원본 옆에 둔다 — pdf·docx·pptx 는 {@code 이름.md}, xlsx·xls 는 시트마다
 * {@code 이름.시트.csv}. 뽑은 글은 원본처럼 읽기만 된다.
 *
 * <p>csv 의 줄 번호가 시트의 행 번호, 칸 순서가 열 순서다 — 빈 행·빈 칸도 자리를 지킨다. 양식(WriteFile template)의
 * 셀 주소를 이 파일에서 그대로 읽게 하려는 것이다.
 *
 * <p>무엇을 어느 원본에서 뽑았는지는 session 맨 위의 기록 파일({@value SessionWorkspaceService#EXTRACTS})에 둔다 — 크기·수정
 * 시각이 같은 원본은 다시 뽑지 않고, 같은 이름의 원본이 새로 올라오면 다시 뽑는다. 사람이 올린 파일이 뽑을 이름을 이미
 * 차지했으면 덮지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkspaceExtracts {

    // 셸이 한 명령에 다루는 양과 같은 자리 — 이보다 큰 글은 뽑아도 어느 명령도 끝까지 읽지 못한다.
    static final int MAX_CHARS = 20_000_000;
    private static final Set<String> DOCUMENTS = Set.of("pdf", "docx", "pptx");
    private static final Set<String> SHEETS = Set.of("xlsx", "xls");
    private static final Set<String> CLOSED = Set.of("hwp", "hwpx");

    private final FileTextExtractor fileTextExtractor;
    private final Map<Path, Object> locks = new ConcurrentHashMap<>();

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
            Set<String> extracted = new HashSet<>();
            done.values().forEach(d -> extracted.addAll(d.made()));
            List<Unreadable> out = new ArrayList<>();
            boolean changed = false;
            for (SessionWorkspaceService.Entry e : workspace.list(userId, sessionId)) {
                String name = e.name();
                String ext = WorkspaceFileKinds.extensionOf(name);
                if (name.startsWith(SessionWorkspaceService.OUTPUT_DIR + "/") || extracted.contains(name)
                        || !(DOCUMENTS.contains(ext) || SHEETS.contains(ext) || CLOSED.contains(ext))) {
                    continue;
                }
                String stamp = e.sizeBytes() + ":" + e.modifiedAt().toEpochMilli();
                Done before = done.get(name);
                if (before != null && before.stamp().equals(stamp)) {
                    continue;
                }
                Done now = extract(dir, name, ext, stamp, before);
                done.put(name, now);
                changed = true;
                if (now.reason() != null) {
                    out.add(new Unreadable(name, now.reason()));
                }
            }
            if (changed) {
                writeRecord(dir, done);
            }
            return out;
        }
    }

    /** 뽑은 파일 이름들, 또는 뽑지 못한 사유 — 둘 중 하나. */
    private record Done(String stamp, List<String> made, String reason) {}

    private Done extract(Path dir, String name, String ext, String stamp, Done before) {
        if (before != null) {
            for (String old : before.made()) {
                try {
                    Files.deleteIfExists(dir.resolve(old));
                } catch (IOException e) {
                    log.debug("old extract {} not removed: {}", old, e.toString());
                }
            }
        }
        if (CLOSED.contains(ext)) {
            return new Done(stamp, List.of(), "." + ext + " does not open here — ask for pdf or docx");
        }
        Path source = dir.resolve(name);
        try {
            Map<String, String> texts = SHEETS.contains(ext) ? sheets(source, name, ext) : Map.of(name + ".md", document(source, name));
            for (String text : texts.values()) {
                if (text.length() > MAX_CHARS) {
                    return new Done(stamp, List.of(), "its text runs past the " + MAX_CHARS
                            + " characters one extract holds — ask for a smaller file or a narrower export");
                }
            }
            List<String> made = new ArrayList<>();
            for (Map.Entry<String, String> t : texts.entrySet()) {
                Path target = dir.resolve(t.getKey());
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    // 사람이 올린 파일이 그 이름을 이미 가졌다 — 덮으면 원본이 사라진다.
                    continue;
                }
                SessionWorkspaceService.writeNoFollow(target, t.getValue().getBytes(StandardCharsets.UTF_8));
                made.add(t.getKey());
            }
            return new Done(stamp, made, null);
        } catch (IllegalArgumentException e) {
            return new Done(stamp, List.of(), e.getMessage());
        } catch (IOException | RuntimeException e) {
            log.warn("extract '{}' failed: {}", name, e.toString());
            return new Done(stamp, List.of(), "it could not be read (" + e.getClass().getSimpleName() + ")");
        }
    }

    private String document(Path source, String name) throws IOException {
        ExtractResult result = fileTextExtractor.extract(name, Files.readAllBytes(source));
        if (!result.extracted()) {
            throw new IllegalArgumentException(result.reason() == null ? "it holds no readable text" : result.reason());
        }
        return result.text();
    }

    // 시트 이름 → csv. 같은 이름으로 접히는 시트는 번호로 비켜 둔다.
    private static Map<String, String> sheets(Path source, String name, String ext) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        if ("xlsx".equals(ext)) {
            XlsxSheets.forEachSheet(source, (sheet, feed) -> {
                CsvSheet csv = new CsvSheet();
                feed.forEachNumberedRow(csv::row);
                put(out, name, sheet, csv.text());
            });
            return out;
        }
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
