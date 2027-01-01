package com.daquv.quviagent.workspace;

import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 파일 하나를 화면이 그릴 모양 — 쪽(PDF)이거나 시트거나 글이다. */
public sealed interface FilePreview {

    /** @param missingFonts {@link DocumentConverter.Converted#missingFonts} */
    record Pdf(byte[] bytes, List<String> missingFonts) implements FilePreview {
    }

    /** 파일 그대로인 PDF — 큰 문서는 화면이 보는 쪽만 나눠 읽으므로 메모리에 올리지 않는다. */
    record StoredPdf(Path file) implements FilePreview {
    }

    /** 화면이 펼치기에 큰 그림의 줄인 사본. */
    record Picture(byte[] bytes, String mediaType) implements FilePreview {
    }

    /**
     * 묶음 파일의 차례.
     *
     * @param files  든 파일의 수 — {@code entries} 는 앞의 것만일 수 있다
     * @param locked 암호가 걸린 것이 있다
     */
    record Archive(String kind, List<Packed> entries, int files, boolean locked) implements FilePreview {
        Archive(List<Packed> entries, int files, boolean locked) {
            this("archive", entries, files, locked);
        }
    }

    /** @param size 푼 크기. 모르면 null */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Packed(String name, Long size) {
    }

    /** 변환할 자리가 없는 배포의 docx·pptx — 모양 없이 글만. {@code cut} 이면 앞부분이다. */
    record Text(String kind, String text, boolean cut) implements FilePreview {
        Text(String text, boolean cut) {
            this("text", text, cut);
        }
    }

    record Sheets(String kind, List<Sheet> sheets, List<Style> styles) implements FilePreview {
        Sheets(List<Sheet> sheets, List<Style> styles) {
            this("sheets", sheets, styles);
        }
    }

    /**
     * @param columns  너비나 숨김을 정한 열만
     * @param merges   {@code [첫 행, 첫 열, 행 수, 열 수]} — 행은 1부터, 열은 0부터
     * @param more     보이는 범위 밖에 행이나 열이 더 있다
     * @param drawings 그리지 않은 차트·그림이 있다
     * @param formulas 계산한 값이 없어 식 그대로 보인 칸이 있다
     */
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    record Sheet(String name, List<Column> columns, List<Row> rows, List<int[]> merges, boolean more, boolean drawings,
                 boolean formulas) {
    }

    /** @param width 글자 수(엑셀의 너비 단위) */
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    record Column(int at, Double width, boolean hidden) {
    }

    /** @param n 시트의 행 번호(1부터) — 빈 행은 오지 않는다 */
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    record Row(int n, boolean hidden, List<Cell> cells) {
    }

    /** @param style {@link Sheets#styles} 의 자리. 모양이 없으면 null */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Cell(int at, String text, Integer style) {
    }

    /** 색은 {@code #rrggbb}. */
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    record Style(boolean bold, boolean italic, boolean underline, boolean strike, boolean wrap, String align, String color,
                 String fill) {
        static final Style PLAIN = new Style(false, false, false, false, false, null, null, null);
    }
}
