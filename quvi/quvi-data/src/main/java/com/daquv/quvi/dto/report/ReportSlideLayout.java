package com.daquv.quvi.dto.report;

import java.util.List;

/**
 * 보고서 화면 하나를 PPT 한 장으로 옮기려고 브라우저(보고서 iframe)가 읽어 보낸 배치.
 * 좌표·크기·글자 크기는 전부 화면 CSS px 이고 원점은 문서 좌상단이다 — 슬라이드 단위로 바꾸는 것은
 * 받는 쪽 몫이다. 색은 {@code #RRGGBB} 또는 {@code #RRGGBBAA}.
 *
 * <p>{@code selection} 은 <b>줄의 목록</b>이다 — 바깥 목록의 차례가 위→아래이고, 한 줄에 담긴 블록들은
 * 왼→오른쪽으로 나란히 선다. 비어 있으면 화면에서 읽은 그대로 담는다.
 */
public record ReportSlideLayout(
        String title,
        double width,
        double height,
        String background,
        List<Element> elements,
        List<Block> blocks,
        List<List<String>> selection) {

    /**
     * 사람이 골라 빼고 자리를 바꾸는 단위 — 화면의 카드 하나다. 나란히 선 카드도 따로 온다.
     *
     * <p>{@code gapBefore} 는 화면에서 이 블록 위에 있던 빈 공간이고, 자리를 바꿔도 블록을 따라간다
     * (옆에 선 블록은 위 여백이 없어 0 이다). {@code row} 는 화면에서 같은 줄이던 것끼리의 묶음 번호,
     * {@code label}·{@code kinds} 는 이름표 — 셋 다 고르는 화면이 쓰고 파일에는 실리지 않는다.
     */
    public record Block(
            String id,
            String label,
            List<String> kinds,
            int row,
            double x,
            double y,
            double w,
            double h,
            double gapBefore) {
    }

    /**
     * {@code kind} 에 따라 쓰는 필드가 갈린다: box(fill·stroke·radius·gradient), text(runs·align·wrap),
     * table(rows·colWidths), chart(chart, 옮길 수 없는 차트면 image), image(image).
     *
     * <p>{@code blockId} 가 비면 어느 블록에도 <b>온전히</b> 들지 않은 것 — 여러 블록에 걸친 배경이다.
     *
     * <p>{@code gradient} 가 있으면 box 는 그것으로 칠하고, {@code fill} 은 그라데이션을 못 그릴 때의 대신 색이다.
     */
    public record Element(
            String kind,
            double x,
            double y,
            double w,
            double h,
            String fill,
            String stroke,
            Double strokeWidth,
            Double radius,
            List<TextRun> runs,
            String align,
            Boolean wrap,
            List<TableRow> rows,
            List<Double> colWidths,
            ChartSpec chart,
            String image,
            String blockId,
            Gradient gradient) {
    }

    /** CSS linear-gradient. {@code angle} 은 CSS 각도(0 = 아래→위, 시계 방향)다. 지점은 2개 이상. */
    public record Gradient(
            double angle,
            List<GradientStop> stops) {
    }

    /** {@code position} 은 그라데이션 선 위의 0~1 자리. */
    public record GradientStop(
            String color,
            double position) {
    }

    /**
     * {@code text} 안의 줄바꿈은 문단 경계다. {@code font} 는 문서가 {@code @font-face} 로 실은 글꼴 이름만 온다(배포 글꼴) —
     * 비면 PPT 기본 글꼴.
     */
    public record TextRun(
            String text,
            Double fontSize,
            Boolean bold,
            Boolean italic,
            Boolean underline,
            String color,
            String font) {
    }

    /** {@code y} 는 표가 아니라 문서 기준이다 — 표를 슬라이드 경계에서 행 단위로 나누는 기준이 된다. */
    public record TableRow(
            double y,
            double h,
            List<TableCell> cells) {
    }

    public record TableCell(
            String text,
            Double fontSize,
            Boolean bold,
            String color,
            String fill,
            String borderColor,
            String align,
            Integer colspan,
            String font) {
    }

    /** Chart.js 인스턴스에서 읽은 차트. {@code type} 은 Chart.js 의 이름 그대로다. */
    public record ChartSpec(
            String type,
            boolean horizontal,
            boolean stacked,
            String title,
            String legend,
            Double fontSize,
            List<String> labels,
            List<ChartDataset> datasets) {
    }

    /**
     * {@code type} 이 비면 차트의 type 을 따른다(막대+꺾은선 혼합에서만 갈린다).
     * scatter 는 {@code xs}·{@code values} 가 짝이고, 그 밖에는 {@code values} 가 labels 와 짝이다.
     * {@code colors} 는 막대·조각마다 색이 다를 때만 온다.
     * {@code valueTexts} 는 화면이 막대·점 곁에 적어 둔 값의 글이다. {@code values} 와 짝이고, 적지 않은 자리는 null 이다.
     */
    public record ChartDataset(
            String type,
            String label,
            List<Double> values,
            List<Double> xs,
            String color,
            List<String> colors,
            boolean fill,
            boolean smooth,
            boolean markers,
            boolean secondaryAxis,
            List<String> valueTexts) {
    }
}
