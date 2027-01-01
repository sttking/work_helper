package com.daquv.quviagent.workspace;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * WriteFile 인자. 확장자가 형식을 정한다 — {@code .xlsx} 는 {@code sheets}(수식은 {@code cells} 로 그 위에), {@code .docx} 는 {@code blocks}, {@code .pptx} 는
 * {@code slides}. {@code template} 을 주면 새로 쓰지 않고 그 파일을 복사해 채운다 — {@code .xlsx} 는 {@code insert}·{@code cells}·
 * {@code placements}, {@code .docx}·{@code .pptx} 는 {@code replacements}·{@code tableEdits}, {@code .pdf} 는 {@code fields}·{@code tableEdits}. {@code .html} 은 셸로 쓴 페이지에 {@code endpoints} 로 Data Endpoint 의 가린
 * 행을 끼운다({@code limit} 은 endpoint 마다 행 상한) — 이 모듈의 라이터는 {@code endpoints}·{@code limit} 를 쓰지 않는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WriteFileArgs(
    String name,
    List<Sheet> sheets,
    List<Block> blocks,
    List<Slide> slides,
    String template,
    List<Cell> cells,
    List<Replacement> replacements,
    List<Placement> placements,
    List<Insert> insert,
    List<TableEdit> tableEdits,
    List<Field> fields,
    List<WorkspaceWhiteboard.Shape> shapes,
    List<String> endpoints,
    Integer limit
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Sheet(String name, List<String> columns, List<List<Object>> rows, List<String> numberColumns) {}

    /** {@code kind} 가 어느 칸을 쓰는지 정한다: heading=level·text, paragraph=text, bullets=items, table=columns·rows. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Block(String kind, Integer level, String text, List<String> items, List<String> columns,
                        List<List<Object>> rows) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Slide(String title, List<String> bullets, List<String> columns, List<List<Object>> rows,
                        String notes) {}

    /**
     * {@code value} 는 문자열·숫자·불리언 — 숫자는 숫자 셀로, 나머지는 글자·불리언 셀로 쓴다. 수식은 {@code formula} 로만 쓴다 — {@code =} 로
     * 시작하는 글이 저절로 수식이 되면 남의 글을 옮겨 적다 수식을 심는다.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cell(String sheet, String ref, Object value, String formula) {
        public Cell(String sheet, String ref, Object value) {
            this(sheet, ref, value, null);
        }
    }

    /** 행이나 열을 {@code at} 앞에 {@code count} 줄 넣는다. {@code at} 은 고치기 전 파일의 행 번호({@code "7"})나 열 글자({@code "E"})다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Insert(String sheet, String at, Integer count) {}

    /**
     * 워드·파워포인트·한글의 표를 고친다({@link TableEdits}).
     *
     * @param cell  자리를 가리키는 칸의 글 전체. {@code nth} 는 그런 칸이 여럿일 때 몇째인지, {@code right}·{@code down} 은 거기서 옮긴 자리
     * @param side  {@code before}·{@code after}, 없으면 {@code after}
     * @param lines 새 줄마다 그 칸들의 글. 없으면 빈 줄 하나
     * @param text  {@code set_cell} 이 적을 글
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TableEdit(String op, String cell, Integer nth, Integer right, Integer down, String side,
                            List<List<String>> lines, String text) {}

    /** pdf 양식의 입력 칸 하나({@link PdfForms}). {@code value} 는 글·숫자, 체크 칸은 불리언. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Field(String name, Object value) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Replacement(String find, String replace) {}

    /** 데이터 답의 결과 표({@code workflowId}·{@code index}) 가운데 {@code where} 에 맞는 행을 {@code sheet!at} 부터 놓는다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Placement(String workflowId, Integer index, String sheet, String at, Map<String, Object> where,
                            List<String> select, Pivot pivot) {}

    /** 열 이름은 표의 열 이름이나 라벨. 순서 목록이 없으면 표에 처음 나온 순서다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Pivot(String rows, String columns, String values, List<Object> rowOrder, List<Object> columnOrder) {}
}
