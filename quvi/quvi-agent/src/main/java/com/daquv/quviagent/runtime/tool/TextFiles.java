package com.daquv.quviagent.runtime.tool;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.workspace.CsvRows;
import com.daquv.quviagent.workspace.FormulaGuard;
import com.daquv.quviagent.workspace.shell.CsvText;

/** 작업 공간에 쓰는 글 파일의 지키기 — csv·tsv 의 BOM 과 수식 칸 막기. */
final class TextFiles {

    private TextFiles() {
    }

    /**
     * csv·tsv 파일을 지킨 것으로 {@code to} 에 다시 쓴다 — BOM 을 앞에 두고(없으면 Windows Excel 이 로컬 인코딩으로 읽어 한글이 깨진다)
     * 수식으로 읽히는 칸은 앞에 {@code '} 를 붙인다(모델이 DB 결과에서 옮긴 글자가 칸에 있을 수 있다). 크기에 상한이 없을 수 있어 통째로
     * 읽지 않는다.
     *
     * @return 다시 썼는가 — 이미 지켜진 파일이면 {@code to} 를 건드리지 않고 false
     */
    static boolean guard(Path from, String ext, Path to) throws IOException {
        char delimiter = "tsv".equals(ext) ? '\t' : ',';
        CsvText.Read read = CsvText.sniff(from);
        boolean formula = false;
        try (CsvRows csv = new CsvRows(read.open(from), delimiter)) {
            for (List<String> row = csv.next(); row != null && !formula; row = csv.next()) {
                formula = row.stream().anyMatch(FormulaGuard::startsLikeFormula);
            }
        }
        if (!formula && read.cleanUtf8WithBom()) {
            return false;
        }
        try (Reader in = read.open(from); Writer out = Files.newBufferedWriter(to, StandardCharsets.UTF_8)) {
            out.write('\uFEFF');
            if (formula) {
                guardRows(in, delimiter, out);
            } else {
                // 칸이 하나도 걸리지 않으면 모델이 쓴 글자를 그대로 둔다 — 줄바꿈·인용을 다시 쓰지 않는다.
                in.transferTo(out);
            }
        }
        return true;
    }

    private static void guardRows(Reader in, char delimiter, Writer out) throws IOException {
        CsvRows csv = new CsvRows(in, delimiter);
        for (List<String> row = csv.next(); row != null; row = csv.next()) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) {
                    out.write(delimiter);
                }
                out.write(quoted(FormulaGuard.guarded(row.get(i)), delimiter));
            }
            out.write("\r\n");
        }
    }

    /** 결과 표 → BOM 이 붙은 csv. 글자 칸은 수식 막기를 지나고, 숫자는 받은 자릿수 그대로 쓴다. */
    static byte[] csv(List<String> header, List<List<Object>> rows) {
        StringBuilder out = new StringBuilder("\uFEFF");
        appendRow(out, new ArrayList<>(header));
        for (List<Object> row : rows) {
            appendRow(out, row);
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendRow(StringBuilder out, List<?> row) {
        for (int i = 0; i < row.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            Object v = row.get(i);
            String cell = v == null ? "" : v instanceof BigDecimal d ? d.toPlainString()
                    : v instanceof Number || v instanceof Boolean ? String.valueOf(v) : FormulaGuard.guarded(String.valueOf(v));
            out.append(quoted(cell, ','));
        }
        out.append("\r\n");
    }

    private static String quoted(String cell, char delimiter) {
        boolean needs = cell.indexOf(delimiter) >= 0 || cell.indexOf('"') >= 0
                || cell.indexOf('\n') >= 0 || cell.indexOf('\r') >= 0;
        return needs ? '"' + cell.replace("\"", "\"\"") + '"' : cell;
    }
}
