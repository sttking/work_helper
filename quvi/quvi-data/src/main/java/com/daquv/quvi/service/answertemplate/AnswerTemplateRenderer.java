package com.daquv.quvi.service.answertemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.dto.query.SqlResult;

/**
 * 답변 템플릿 + 전수 결과표 → 값이 채워진 문장. 상태가 없다.
 *
 * <p>반쯤 채운 문장은 없다 — 구멍 하나라도 못 채우면 전체가 {@link TemplateEvalException} 이다.
 */
public final class AnswerTemplateRenderer {

    /** @param parts 문장을 이룬 조각 순서 그대로. 이어 붙이면 {@code text} 다 */
    public record Rendered(String text, List<Part> parts) {
    }

    /** @param expression 채운 구멍의 식. 리터럴 조각이면 null */
    public record Part(String text, String expression) {
    }

    /**
     * @param holes    문장에 있는 구멍 수
     * @param rendered 문제가 없을 때만 있다
     * @param problems 못 채운 구멍들 — 린터처럼 첫 실패에서 멈추지 않고 전부 모은다
     */
    public record Filled(int holes, Rendered rendered, List<TemplateProblem> problems) {
    }

    private final String language;

    public AnswerTemplateRenderer() {
        this(SeedPromptLanguage.KOREAN);
    }

    /** @param language {@link SeedPromptLanguage#code()} — 값 목록을 접는 문구("…등 n개")가 이것을 따른다. null 이면 한국어 */
    public AnswerTemplateRenderer(String language) {
        this.language = language;
    }

    /**
     * @param template 호출자가 쓴 원문 — {@code f"…"} 마커와 이중 중괄호가 붙어 있을 수 있다
     * @param tables   키가 곧 템플릿의 테이블 참조명({@code table1}…). 표본이 아니라 전수여야 한다
     * @throws TemplateEvalException 문법 밖·없는 컬럼·정의되지 않는 값(구멍이 여럿 틀려도 첫 구멍의 것). 0 나누기는
     *                               {@link TemplateDivisionByZeroException}
     */
    public Rendered render(String template, Map<String, SqlResult> tables) {
        Filled filled = fill(template, tables);
        if (!filled.problems().isEmpty()) {
            throw filled.problems().get(0).cause();
        }
        return filled.rendered();
    }

    /** {@link #render} 와 같되 못 채운 구멍을 던지지 않고 구멍마다 지적으로 돌려준다. */
    public Filled fill(String template, Map<String, SqlResult> tables) {
        if (template == null || template.isEmpty()) {
            return new Filled(0, new Rendered("", List.of()), List.of());
        }
        Map<String, TemplateAdvice.Shape> columns = new LinkedHashMap<>();
        if (tables != null) {
            tables.forEach((name, result) -> columns.put(name, shapeOf(result)));
        }
        AnswerTemplate parsed;
        try {
            parsed = AnswerTemplate.parse(normalizeBraces(stripMarker(template)));
        } catch (TemplateEvalException e) {
            return new Filled(0, null, List.of(problem(0, null, e, columns)));
        }
        FormulaEvaluator evaluator = new FormulaEvaluator(ResultTables.of(tables), language);
        StringBuilder text = new StringBuilder();
        List<Part> parts = new ArrayList<>();
        List<TemplateProblem> problems = new ArrayList<>();
        int holes = 0;
        for (AnswerTemplate.Segment segment : parsed.segments()) {
            Part part;
            if (segment instanceof AnswerTemplate.Segment.Literal literal) {
                part = new Part(literal.text(), null);
            } else {
                holes++;
                AnswerTemplate.Segment.Hole hole = (AnswerTemplate.Segment.Hole) segment;
                try {
                    Object value = renderable(FormulaEvaluator.single(evaluator.evaluate(FormulaParser.parse(hole.expression()))));
                    part = new Part(ValueFormat.format(convert(value, hole.conversion()), hole.formatSpec(), language),
                            hole.expression());
                } catch (TemplateEvalException e) {
                    problems.add(problem(holes, hole.expression(), e, columns));
                    continue;
                } catch (RuntimeException e) {
                    // 모델이 쓴 식이 던지는 자바 예외는 고칠 수 있는 문제로 접는다 — 새어 나가면 내부 오류로 끝난다.
                    problems.add(problem(holes, hole.expression(), new TemplateEvalException(
                            TemplateRule.SYNTAX, "this hole cannot be evaluated: " + e.getMessage()), columns));
                    continue;
                }
            }
            parts.add(part);
            text.append(part.text());
        }
        return problems.isEmpty()
                ? new Filled(holes, new Rendered(text.toString(), parts), List.of())
                : new Filled(holes, null, problems);
    }

    // 수 컬럼은 첫 비어 있지 않은 셀로 가린다 — 도구가 건네는 표의 헤더는 종류를 알려 주지 않는다.
    private static TemplateAdvice.Shape shapeOf(SqlResult result) {
        if (result == null) {
            return new TemplateAdvice.Shape(List.of(), 0);
        }
        List<TemplateAdvice.Column> columns = new ArrayList<>();
        List<String> names = result.columnNames();
        for (int i = 0; i < names.size(); i++) {
            Object first = null;
            for (Object[] row : result.rows()) {
                if (row != null && i < row.length && row[i] != null) {
                    first = row[i];
                    break;
                }
            }
            columns.add(new TemplateAdvice.Column(names.get(i), first instanceof Number));
        }
        return new TemplateAdvice.Shape(columns, result.rowCount());
    }

    private static TemplateProblem problem(int hole, String expression, TemplateEvalException e,
                                           Map<String, TemplateAdvice.Shape> columns) {
        TemplateAdvice.Advice advice = TemplateAdvice.of(e.rule(), expression, columns);
        return new TemplateProblem(hole, expression, e.rule(), e.getMessage(), advice.fix(), advice.example(), e);
    }

    /**
     * 표나 (행이 하나가 아닌) 컬럼 자체는 값이 아니다 — 막지 않으면 자바 객체 식별자가 그대로 답변 문장이 된다.
     * 문법이 닫혀 있어도 {@code {df}} 한 글자로 여기까지 올 수 있다.
     */
    private static Object renderable(Object value) {
        if (value instanceof ResultTables || value instanceof ResultTable
                || value instanceof ColumnVector) {
            throw new TemplateEvalException(TemplateRule.NOT_A_VALUE,
                    "a whole table or column cannot go into a sentence; take a value from it: " + value);
        }
        return value;
    }

    private Object convert(Object value, char conversion) {
        return switch (conversion) {
            case 's' -> ValueText.text(value, language);
            case 'r' -> ValueText.repr(value, language);
            case 'a' -> ValueText.ascii(value, language);
            default -> value;
        };
    }

    /** 호출자가 f-string 리터럴 통째로 주는 경우 — {@code f"…"} / {@code f'…'}. */
    private static String stripMarker(String template) {
        if (template.length() < 3 || template.charAt(0) != 'f') {
            return template;
        }
        char quote = template.charAt(1);
        return (quote == '"' || quote == '\'') && template.charAt(template.length() - 1) == quote
                ? template.substring(2, template.length() - 1) : template;
    }

    // 문장에 리터럴 중괄호를 넣을 방법은 애초에 없으므로, prompt 이스케이프 습관으로 겹친 중괄호는 홑겹으로 읽는다.
    private static String normalizeBraces(String template) {
        return template.replaceAll("\\{\\{+", "{").replaceAll("\\}\\}+", "}");
    }
}
