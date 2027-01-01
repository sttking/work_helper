package com.daquv.quvi.agent.common.tool.workspace;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * WriteFile 인자. 확장자가 형식을 정한다 — {@code .xlsx} 는 {@code sheets}, {@code .docx} 는 {@code blocks}, {@code .pptx} 는
 * {@code slides}. {@code template} 을 주면 새로 쓰지 않고 그 파일을 복사해 채운다 — {@code .xlsx} 는 {@code cells}·{@code placements},
 * {@code .docx}·{@code .pptx} 는 {@code replacements}. {@code .html} 은 셸로 쓴 페이지에 {@code endpoints} 로 Data Endpoint 의 가린
 * 행을 끼운다({@code limit} 은 endpoint 마다 행 상한).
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
    // 함정: queries 는 옛 이름이다. 진행 중인 대화의 이력이 옛 인자를 따라 하고, ignoreUnknown 이라 안 받으면 오류 없이 데이터가
    // 빠진 파일이 써진다. 이름을 바꿔도 schema 에는 endpoints 만 있다.
    @JsonAlias("queries")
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

    /** {@code value} 는 문자열·숫자·불리언 — 숫자는 숫자 셀로, 나머지는 글자·불리언 셀로 쓴다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cell(String sheet, String ref, Object value) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Replacement(String find, String replace) {}

    /** AskData 답의 표({@code workflowId}·{@code index}) 가운데 {@code where} 에 맞는 행을 {@code sheet!at} 부터 놓는다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Placement(String workflowId, Integer index, String sheet, String at, Map<String, Object> where,
                            List<String> select, Pivot pivot) {}

    /** 열 이름은 표의 열 이름이나 라벨. 순서 목록이 없으면 표에 처음 나온 순서다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Pivot(String rows, String columns, String values, List<Object> rowOrder, List<Object> columnOrder) {}
}
