package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportDeckLayout;
import com.daquv.quvi.dto.report.ReportSlideLayout;
import com.daquv.quvi.dto.report.ReportSlideLayout.Block;
import com.daquv.quvi.dto.report.ReportSlideLayout.ChartDataset;
import com.daquv.quvi.dto.report.ReportSlideLayout.ChartSpec;
import com.daquv.quvi.dto.report.ReportSlideLayout.Element;
import com.daquv.quvi.dto.report.ReportSlideLayout.Gradient;
import com.daquv.quvi.dto.report.ReportSlideLayout.GradientStop;
import com.daquv.quvi.dto.report.ReportSlideLayout.TableCell;
import com.daquv.quvi.dto.report.ReportSlideLayout.TableRow;
import com.daquv.quvi.dto.report.ReportSlideLayout.TextRun;
import com.daquv.quvi.dto.report.ReportSlidePlan;
import com.daquv.quvi.dto.report.ReportSlidePlan.Placement;
import com.daquv.quvi.exception.BusinessException;
import org.apache.poi.common.usermodel.fonts.FontGroup;
import org.apache.poi.xddf.usermodel.chart.XDDFBarChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFDoughnutChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFLineChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFPieChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFRadarChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFScatterChartData;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFAutoShape;
import org.apache.poi.xslf.usermodel.XSLFChart;
import org.apache.poi.xslf.usermodel.XSLFGraphicFrame;
import org.apache.poi.xslf.usermodel.XSLFPictureShape;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.drawingml.x2006.main.CTGradientFillProperties;
import org.openxmlformats.schemas.drawingml.x2006.main.CTGradientStop;
import org.openxmlformats.schemas.presentationml.x2006.main.CTShape;

import java.awt.geom.Rectangle2D;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * Purpose: invariant — 보고서 화면의 Chart.js 차트는 그림이 아니라 값이 워크북에 딸린 PPT 기본 차트로 들어가
 *          PowerPoint 에서 데이터를 고칠 수 있다. 기본 차트로 옮길 수 없는 차트만 브라우저가 보낸 그림으로 대신한다.
 *          + invariant — 화면 하나(최상위·상세·모달·페이지)가 슬라이드 한 장이고, 보낸 화면 차례가 슬라이드 차례다.
 *          화면마다 고른 구역은 그 장에만 걸린다.
 *          + invariant — 화면이 아무리 길어도 그 화면은 한 장이고 화면 전체가 그 안에 들어간다. 세로로 긴 화면은
 *          요소 경계(표는 행)에서 잘려 왼→오른쪽 칸으로 나란히 서며, 칸은 배율이 가장 커지는 수로 정해지고
 *          그 칸들은 고르게 채워진다(앞 칸부터 채워 마지막 칸만 비우지 않는다).
 *          아주 긴 화면은 그만큼 줄고, 기본 차트의 제목·축·범례 글도 다른 글처럼 크기 하한 없이 함께 준다.
 *          + invariant — 담을 구역을 고른 호출은 고른 것만 고른 대로 다시 쌓아 담는다. 선택은 줄의 목록이라 한 줄에
 *          둘 이상이면 왼→오른쪽으로 나란히 서고, 빼면 그 자리도 함께 사라지며, 줄 위 여백은 그 줄을 따라간다.
 *          고르는 창의 미리보기는 파일과 같은 판정이 낸 자리를 받아 그린다.
 *          + incident — 2026-09-16 한 줄로 보이던 제목·수치가 PPT 에서 접혀 아래 글과 겹쳤다: 화면 글꼴보다
 *          넓은 PPT 글꼴이 딱 맞는 폭에서 마지막 낱말을 떨어뜨렸다.
 *          + incident — 2026-09-30 그라데이션으로 칠한 카드가 PPT 에서 상자 없이 흰 글씨만 남아 흰 슬라이드에 묻혔다(#1572).
 *          + incident — 2026-09-14 PPT 에 그래프가 뜨지 않았다: (1) poi-ooxml-lite 에 없는 스키마 타입(marker size·bar
 *          overlap)을 쓰는 설정자가 변환 중 예외를 냈고, (2) addChart 가 EMU 를 받는데 pt 를 넘겨 차트가 1pt 미만 크기로 들어갔다.
 *
 * Rule: CR-C31, CR-C33, CR-C34
 */
class ReportPptxWriterTest {

    // 1×1 투명 PNG.
    private static final String PNG = "data:image/png;base64,"
            + "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==";

    private final ReportPptxWriter writer = new ReportPptxWriter();

    @Test
    void barChartIsNativeChartWhoseValuesLiveInEmbeddedWorkbook() throws Exception {
        ChartSpec spec = new ChartSpec("bar", false, false, null, "top", 12d,
                List.of("1월", "2월", "3월"),
                List.of(dataset("bar", "매출", List.of(10d, 20d, 30d), false)));

        try (XMLSlideShow ppt = reopen(layout(chart(spec, null)))) {
            assertThat(ppt.getCharts()).hasSize(1);
            assertThat(pictures(ppt)).isEmpty();

            XSLFChart chart = ppt.getCharts().get(0);
            XDDFChartData data = chart.getChartSeries().get(0);
            assertThat(data).isInstanceOf(XDDFBarChartData.class);
            assertThat(data.getSeries(0).getValuesData().getPointAt(2)).isEqualTo(30d);

            XSSFSheet sheet = chart.getWorkbook().getSheetAt(0);
            assertThat(sheet.getRow(0).getCell(1).getStringCellValue()).isEqualTo("매출");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).isEqualTo("2월");
            assertThat(sheet.getRow(2).getCell(1).getNumericCellValue()).isEqualTo(20d);
        }
    }

    // incident (2026-12-30): 화면의 막대 위에 적힌 값이 PPT 와 그 PDF 에는 없었다.
    @Test
    void theValuesTheScreenWritesAreWrittenBesideTheBars() throws Exception {
        assertThat(labelsOf(List.of(1200d, 900d), Arrays.asList("1,200", "900")))
                .contains("formatCode=\"#,##0\"").contains("showVal val=\"1\"").doesNotContain("<c:dLbl>");
        assertThat(labelsOf(List.of(12000d, 70d), Arrays.asList("1.2만 <원>", null)))
                .contains("1.2만 &lt;원>").containsOnlyOnce("<c:dLbl>").doesNotContain("formatCode=\"#,##0");
        assertThat(labelsOf(List.of(1d, 2d), null)).doesNotContain("dLbls");
    }

    // PPT 는 막대를 먼저 그린다. 꺾은선이 앞에 선 혼합 차트에서도 값은 그것을 적은 계열에 붙는다.
    @Test
    void theValuesStayWithTheirSeriesWhenALineComesBeforeTheBars() throws Exception {
        for (boolean secondary : new boolean[]{false, true}) {
            ChartDataset line = dataset("line", "이익률", List.of(12.1d, 10.2d), secondary);
            ChartDataset bar = new ChartDataset("bar", "매출", List.of(1200d, 900d), null, "#3B4951", null, false, false, false, false,
                    List.of("1,200", "900"));
            ChartSpec spec = new ChartSpec("bar", false, false, null, "none", 12d, List.of("1월", "2월"), List.of(line, bar));
            try (XMLSlideShow ppt = reopen(layout(chart(spec, null)))) {
                var plot = ppt.getCharts().get(0).getCTChart().getPlotArea();
                assertThat(plot.getBarChartArray(0).getSerArray(0).xmlText()).contains("formatCode=\"#,##0\"");
                assertThat(plot.getLineChartArray(0).getSerArray(0).xmlText()).doesNotContain("dLbls");
            }
        }
    }

    private String labelsOf(List<Double> values, List<String> texts) throws Exception {
        ChartDataset ds = new ChartDataset("bar", "매출", values, null, "#3B4951", null, false, false, false, false, texts);
        try (XMLSlideShow ppt = reopen(layout(chart(new ChartSpec("bar", false, false, null, "none", 12d, List.of("1월", "2월"), List.of(ds)), null)))) {
            return ppt.getCharts().get(0).getCTChart().getPlotArea().getBarChartArray(0).getSerArray(0).xmlText();
        }
    }

    @Test
    void mixedBarAndLineOnSecondaryAxisKeepBothSeriesKinds() throws Exception {
        ChartSpec spec = new ChartSpec("bar", false, false, "매출과 이익률", "bottom", 12d,
                List.of("A", "B"),
                List.of(dataset("bar", "매출", List.of(1d, 2d), false),
                        dataset("line", "이익률", List.of(0.1, 0.2), true)));

        try (XMLSlideShow ppt = reopen(layout(chart(spec, null)))) {
            List<XDDFChartData> series = ppt.getCharts().get(0).getChartSeries();
            assertThat(series).extracting(Object::getClass)
                    .containsExactlyInAnyOrder(XDDFBarChartData.class, XDDFLineChartData.class);
        }
    }

    @Test
    void stackedHorizontalBarsAndMarkedLinesSurviveTheLiteSchemaJar() throws Exception {
        ChartSpec stacked = new ChartSpec("bar", true, true, null, "top", 12d, List.of("A", "B"),
                List.of(dataset("bar", "x", List.of(1d, 2d), false), dataset("bar", "y", List.of(3d, 4d), false)));
        ChartSpec marked = new ChartSpec("line", false, false, null, "top", 12d, List.of("A", "B"),
                List.of(dataset("line", "z", List.of(1d, 2d), false)));

        try (XMLSlideShow ppt = reopen(layout(chart(stacked, null), chartAt(marked, 400)))) {
            // 변환이 실패하면 틀은 걷히지만 차트 파트는 패키지에 남는다 — 슬라이드 위의 차트 틀을 센다.
            long frames = ppt.getSlides().stream()
                    .flatMap(slide -> slide.getShapes().stream())
                    .filter(shape -> shape instanceof XSLFGraphicFrame frame && frame.hasChart())
                    .count();
            assertThat(frames).isEqualTo(2);
        }
    }

    @Test
    void chartFrameKeepsTheOnScreenSize() throws Exception {
        ChartSpec spec = new ChartSpec("bar", false, false, null, "top", 12d, List.of("A"),
                List.of(dataset("bar", "x", List.of(1d), false)));

        try (XMLSlideShow ppt = reopen(layout(chart(spec, null)))) {
            XSLFGraphicFrame frame = ppt.getSlides().get(0).getShapes().stream()
                    .filter(XSLFGraphicFrame.class::isInstance).map(XSLFGraphicFrame.class::cast)
                    .findFirst().orElseThrow();
            // 화면 600×300px 차트 하나뿐이면 한 장에 그대로 들어간다 — 배율 1(줄이지도 키우지도 않는다).
            assertThat(frame.getAnchor().getWidth()).isCloseTo(600, within(1.0));
            assertThat(frame.getAnchor().getHeight()).isCloseTo(300, within(1.0));
        }
    }

    @Test
    void howeverTallTheScreenIsEverythingLandsOnOneSlide() throws Exception {
        ChartSpec spec = new ChartSpec("bar", false, false, null, "top", 12d, List.of("A", "B"),
                List.of(dataset("bar", "x", List.of(1d, 2d), false)));
        List<Element> tall = new ArrayList<>(List.of(text(0, 40)));
        for (int i = 0; i < 12; i++) {
            tall.add(box(20, 100 + i * 400, 360));
            tall.add(chartAt(spec, 140 + i * 400));
        }

        try (XMLSlideShow ppt = reopen(layout(tall.toArray(new Element[0])))) {
            assertThat(ppt.getSlides()).hasSize(1);
            long frames = ppt.getSlides().get(0).getShapes().stream()
                    .filter(shape -> shape instanceof XSLFGraphicFrame frame && frame.hasChart())
                    .count();
            assertThat(frames).isEqualTo(12);
        }
    }

    @Test
    void chartTextShrinksWithTheViewWithoutAFloor() throws Exception {
        ChartSpec spec = new ChartSpec("bar", false, false, "제목", "top", 12d, List.of("A", "B"),
                List.of(dataset("bar", "x", List.of(1d, 2d), false)));
        List<Element> tall = new ArrayList<>();
        for (int i = 0; i < 60; i++) tall.add(chartAt(spec, 40 + i * 320));

        try (XMLSlideShow ppt = reopen(layout(tall.toArray(new Element[0])))) {
            XSLFGraphicFrame frame = ppt.getSlides().get(0).getShapes().stream()
                    .filter(XSLFGraphicFrame.class::isInstance).map(XSLFGraphicFrame.class::cast)
                    .findFirst().orElseThrow();
            double scale = frame.getAnchor().getWidth() / 600;
            assertThat(12 * scale).isLessThan(6);

            // 제목·축·범례의 글 서식은 각자의 defRPr 에 sz(1/100pt)로 들어간다.
            List<Double> sizes = Pattern.compile("<a:defRPr sz=\"(\\d+)\"")
                    .matcher(ppt.getCharts().get(0).getCTChartSpace().xmlText()).results()
                    .map(m -> Integer.parseInt(m.group(1)) / 100.0).toList();
            assertThat(sizes).hasSizeGreaterThanOrEqualTo(4).allSatisfy(size -> assertThat(size)
                    .satisfiesAnyOf(v -> assertThat(v).isCloseTo(12 * scale, within(0.02)),
                            v -> assertThat(v).isCloseTo(12 * scale * 1.15, within(0.02))));
        }
    }

    @Test
    void aScreenTallerThanTheSlideIsStoodUpAsSideBySideColumns() {
        List<Element> elements = new ArrayList<>(List.of(text(0, 40)));
        for (int i = 0; i < 8; i++) {
            elements.add(box(20, 60 + i * 300, 260));    // 카드 8장 — 세로 2400px 남짓
        }

        List<ReportPptxWriter.Page> columns = ReportPptxWriter.columns(elements, 1280);

        // 한 칸(세로 맞춤)보다 크게 담긴다 — 그러려고 칸을 나눈다.
        double contentHeight = 2400;
        assertThat(columns.size()).isGreaterThan(1);
        assertThat(columns.get(0).scale()).isGreaterThan(492 / contentHeight);
        assertThat(columns).extracting(ReportPptxWriter.Page::scale).containsOnly(columns.get(0).scale());
        // 칸은 왼→오른쪽으로 서고 슬라이드(가로 960pt, 여백 24pt) 안에 머문다.
        List<Rectangle2D> cards = columns.stream()
                .map(p -> p.rect(20, p.viewTop(), 800, 10)).toList();
        for (int i = 1; i < cards.size(); i++) {
            assertThat(cards.get(i).getX()).isGreaterThan(cards.get(i - 1).getMaxX());
        }
        assertThat(cards.get(0).getX()).isGreaterThanOrEqualTo(24 - 0.01);
        assertThat(cards.get(cards.size() - 1).getMaxX()).isLessThanOrEqualTo(960 - 24 + 0.01);
        // 어느 요소도 칸 사이로 빠지지 않는다 — own 구간이 이어 붙어 화면 전체를 덮는다.
        assertThat(columns.get(0).ownTop()).isEqualTo(-Double.MAX_VALUE);
        assertThat(columns.get(columns.size() - 1).ownBottom()).isEqualTo(Double.MAX_VALUE);
        for (int i = 1; i < columns.size(); i++) {
            assertThat(columns.get(i).ownTop()).isEqualTo(columns.get(i - 1).ownBottom());
        }
        assertNoCutCrosses(columns.stream().map(p -> new double[]{p.viewTop(), p.viewBottom()}).toList(),
                elements.stream().map(e -> new double[]{e.y(), e.y() + e.h()}).toList());
    }

    @Test
    void everySupportedChartTypeBecomesItsNativeKind() throws Exception {
        Map<String, Class<? extends XDDFChartData>> expected = Map.of(
                "line", XDDFLineChartData.class,
                "pie", XDDFPieChartData.class,
                "doughnut", XDDFDoughnutChartData.class,
                "radar", XDDFRadarChartData.class,
                "scatter", XDDFScatterChartData.class);
        for (var entry : expected.entrySet()) {
            ChartDataset ds = new ChartDataset(null, "계열", List.of(3d, 4d), List.of(1d, 2d), "#3B4951",
                    List.of("#3B4951", "#E54E2B"), false, false, true, false, null);
            ChartSpec spec = new ChartSpec(entry.getKey(), false, false, null, "none", 12d, List.of("가", "나"), List.of(ds));

            try (XMLSlideShow ppt = reopen(layout(chart(spec, null)))) {
                assertThat(ppt.getCharts()).as(entry.getKey()).hasSize(1);
                assertThat(ppt.getCharts().get(0).getChartSeries().get(0)).as(entry.getKey())
                        .isInstanceOf(entry.getValue());
            }
        }
    }

    @Test
    void chartThatCannotBeNativeFallsBackToBrowserImage() throws Exception {
        ChartSpec bubble = new ChartSpec("bubble", false, false, null, "top", 12d, List.of(),
                List.of(dataset("bubble", "b", List.of(1d), false)));

        try (XMLSlideShow ppt = reopen(layout(chart(bubble, PNG)))) {
            assertThat(ppt.getCharts()).isEmpty();
            assertThat(pictures(ppt)).hasSize(1);
        }
    }

    @Test
    void pieWithSeveralDatasetsFallsBackToBrowserImageSoNoSeriesIsLost() throws Exception {
        List<String> labels = List.of("가", "나");
        ChartSpec onePie = new ChartSpec("pie", false, false, null, "top", 12d, labels,
                List.of(dataset(null, "a", List.of(1d, 2d), false)));
        ChartSpec twoPies = new ChartSpec("pie", false, false, null, "top", 12d, labels,
                List.of(dataset(null, "a", List.of(1d, 2d), false), dataset(null, "b", List.of(3d, 4d), false)));
        ChartSpec twoRings = new ChartSpec("doughnut", false, false, null, "top", 12d, labels,
                List.of(dataset(null, "a", List.of(1d, 2d), false), dataset(null, "b", List.of(3d, 4d), false)));

        try (XMLSlideShow ppt = reopen(layout(chart(twoPies, PNG)))) {
            assertThat(ppt.getCharts()).isEmpty();
            assertThat(pictures(ppt)).hasSize(1);
        }
        try (XMLSlideShow ppt = reopen(layout(chart(onePie, PNG)))) {
            assertThat(ppt.getCharts()).hasSize(1);
        }
        try (XMLSlideShow ppt = reopen(layout(chart(twoRings, PNG)))) {
            assertThat(ppt.getCharts()).hasSize(1);
            assertThat(ppt.getCharts().get(0).getChartSeries().get(0).getSeriesCount()).isEqualTo(2);
        }
    }

    @Test
    void columnsAreCutOnlyBetweenElementsThatFitInOneColumn() {
        double pageHeight = 600;
        List<Element> elements = List.of(
                box(0, 0, 2000),      // 여러 칸에 걸친 배경 — 자르는 자리를 막지 않는다
                box(20, 0, 300),
                box(20, 350, 20),
                box(20, 500, 400),    // 한 칸 한도(600)를 가로지르는 카드 — 그 위에서 잘려야 한다
                box(20, 950, 50));

        List<double[]> pages = ReportPptxWriter.paginate(elements, pageHeight);

        assertThat(pages).hasSize(2);
        assertThat(pages.get(0)[1]).isEqualTo(500);
        assertNoCutCrosses(pages, elements.subList(1, elements.size()).stream()
                .map(e -> new double[]{e.y(), e.y() + e.h()}).toList());
    }

    @Test
    void longTableIsCutOnRowBoundaries() {
        List<TableRow> rows = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            rows.add(new TableRow(100 + i * 45, 45, List.of(new TableCell("r" + i, 12d, false, null, null, null, null, 1, null))));
        }
        Element table = new Element("table", 0, 100, 800, 30 * 45, null, null, null, null,
                null, null, null, rows, List.of(800d), null, null, null, null);

        List<double[]> pages = ReportPptxWriter.paginate(List.of(table), 600);

        assertThat(pages.size()).isGreaterThan(2);
        assertNoCutCrosses(pages, rows.stream().map(r -> new double[]{r.y(), r.y() + r.h()}).toList());
    }

    @Test
    void oneLineTextGetsRoomSoAWiderPptFontCannotFoldIt() throws Exception {
        Element left = new Element("text", 100, 40, 200, 30, null, null, null, null,
                List.of(new TextRun("155,207.48 톤", 24d, true, false, false, "#111827", null)),
                "left", false, null, null, null, null, null, null);
        Element centered = new Element("text", 100, 100, 200, 30, null, null, null, null,
                List.of(new TextRun("가운데", 24d, false, false, false, null, null)),
                "center", false, null, null, null, null, null, null);

        try (XMLSlideShow ppt = reopen(layout(left, centered))) {
            List<XSLFTextBox> boxes = ppt.getSlides().get(0).getShapes().stream()
                    .filter(XSLFTextBox.class::isInstance).map(XSLFTextBox.class::cast).toList();
            assertThat(boxes).hasSize(2);
            assertThat(boxes).allSatisfy(b -> {
                assertThat(b.getWordWrap()).isFalse();
                assertThat(b.getAnchor().getWidth()).isGreaterThan(200);
            });
            // 넓히는 쪽은 글이 붙박인 변의 반대쪽이다 — 왼쪽 정렬은 왼쪽 끝이, 가운데 정렬은 가운데가 제자리.
            assertThat(boxes.get(0).getAnchor().getX())
                    .isCloseTo(boxes.get(1).getAnchor().getCenterX() - 100, within(1.0));
        }
    }

    @Test
    void aDeploymentFontNamedOnTheScreenGoesIntoThePpt_otherTextKeepsTheDefault() throws Exception {
        Element named = new Element("text", 100, 40, 200, 30, null, null, null, null,
                List.of(new TextRun("제목", 24d, true, false, false, "#111827", "Pretendard Variable")),
                "left", false, null, null, null, null, null, null);
        Element plain = new Element("text", 100, 100, 200, 30, null, null, null, null,
                List.of(new TextRun("기본", 24d, false, false, false, null, null)),
                "left", false, null, null, null, null, null, null);
        Element table = new Element("table", 100, 160, 400, 45, null, null, null, null, null, null, null,
                List.of(new TableRow(160, 45, List.of(
                        new TableCell("칸", 12d, false, null, null, null, null, 1, "Pretendard Variable")))),
                List.of(400d), null, null, null, null);

        try (XMLSlideShow ppt = reopen(layout(named, plain, table))) {
            List<String> fonts = ppt.getSlides().get(0).getShapes().stream()
                    .filter(XSLFTextShape.class::isInstance).map(XSLFTextShape.class::cast)
                    .flatMap(s -> s.getTextParagraphs().stream())
                    .flatMap(p -> p.getTextRuns().stream())
                    .map(r -> r.getRawText() + "=" + r.getFontFamily(FontGroup.EAST_ASIAN))
                    .toList();
            List<String> cells = ppt.getSlides().get(0).getShapes().stream()
                    .filter(XSLFTable.class::isInstance).map(XSLFTable.class::cast)
                    .flatMap(t -> t.getRows().stream()).flatMap(r -> r.getCells().stream())
                    .flatMap(c -> c.getTextParagraphs().stream()).flatMap(p -> p.getTextRuns().stream())
                    .map(r -> r.getRawText() + "=" + r.getFontFamily(FontGroup.EAST_ASIAN))
                    .toList();
            assertThat(fonts).contains("제목=Pretendard Variable", "기본=맑은 고딕");
            assertThat(cells).containsExactly("칸=Pretendard Variable");
        }
    }

    @Test
    void gradientCardIsFilledWithANativeGradientAtTheScreenAngle() throws Exception {
        Gradient gradient = new Gradient(135, List.of(
                new GradientStop("#3B4951", 0), new GradientStop("#263137", 0.6), new GradientStop("#26313700", 1)));
        Element card = new Element("box", 20, 20, 600, 120, "#313D44", null, null, 12d,
                null, null, null, null, null, null, null, null, gradient);

        try (XMLSlideShow ppt = reopen(layout(card))) {
            XSLFAutoShape shape = ppt.getSlides().get(0).getShapes().stream()
                    .filter(XSLFAutoShape.class::isInstance).map(XSLFAutoShape.class::cast)
                    .filter(s -> ((CTShape) s.getXmlObject()).getSpPr().isSetGradFill())
                    .findFirst().orElseThrow();
            CTGradientFillProperties fill = ((CTShape) shape.getXmlObject()).getSpPr().getGradFill();
            assertThat(((CTShape) shape.getXmlObject()).getSpPr().isSetSolidFill()).isFalse();

            List<CTGradientStop> stops = List.of(fill.getGsLst().getGsArray());
            assertThat(stops).extracting(gs -> ((Number) gs.getPos()).intValue()).containsExactly(0, 60_000, 100_000);
            assertThat(stops.get(0).getSrgbClr().getVal()).containsExactly(0x3B, 0x49, 0x51);
            // 다 비친 끝 지점은 칠하지 않음이 아니라 투명한 색으로 남아 사라지는 끝을 만든다.
            assertThat(stops.get(2).getSrgbClr().getAlphaArray(0).getVal()).isEqualTo(0);
            // CSS 135°(오른쪽 아래로) = PPT 45°.
            assertThat(fill.getLin().getAng()).isEqualTo(45 * 60_000);
        }
    }

    @Test
    void pickedBlocksAreRestackedInTheChosenOrderAndTheRestIsDropped() {
        List<Block> blocks = List.of(
                block("b0", 0, 100, 0),        // 표지 — 화면 맨 위라 제 위 여백이 없다
                block("b1", 140, 200, 40),
                block("b2", 380, 100, 40));
        List<TableRow> rows = List.of(
                new TableRow(380, 50, List.of(new TableCell("r0", 12d, false, null, null, null, null, 1, null))),
                new TableRow(430, 50, List.of(new TableCell("r1", 12d, false, null, null, null, null, 1, null))));
        List<Element> elements = List.of(
                box(0, 0, 480),                // 화면 전체를 감싼 배경 — 어느 블록 것도 아니다
                box(20, 0, 100, "b0"),
                box(20, 140, 200, "b1"),
                new Element("table", 20, 380, 800, 100, null, null, null, null,
                        null, null, null, rows, List.of(800d), null, null, "b2", null));

        List<Element> arranged = ReportPptxWriter.arrange(elements, blocks, List.of(List.of("b2"), List.of("b0")));

        // 고르지 않은 b1 은 사라지고, 남은 둘은 고른 순서대로 붙어 선다. 맨 위였던 b0 는 제 위 여백이
        // 없어 다른 블록들이 쓰던 간격(40)을 빌린다 — 안 그러면 앞 블록에 들러붙는다.
        assertThat(arranged).extracting(Element::blockId).containsExactly(null, "b0", "b2");
        assertThat(byBlock(arranged, "b2").y()).isEqualTo(0);
        assertThat(byBlock(arranged, "b0").y()).isEqualTo(140);
        // 표의 행도 함께 옮겨진다 — 안 옮기면 표만 제자리에 남는다.
        assertThat(byBlock(arranged, "b2").rows()).extracting(TableRow::y).containsExactly(0d, 50d);
        // 화면 전체를 감싼 배경은 새로 쌓은 높이에 맞춰 살아남는다.
        assertThat(arranged.get(0).y()).isEqualTo(0);
        assertThat(arranged.get(0).h()).isEqualTo(240);
    }

    @Test
    void aSelectionThatIsStillTheScreensRowsKeepsTheScreensPlacement() {
        // 둘째 줄의 두 카드는 간격도 위 끝도 제각각이고, 그 둘만 감싼 배경이 걸쳐 있다.
        List<Block> blocks = List.of(
                new Block("b0", "구역 b0", List.of(), 0, 20, 0, 800, 100, 0),
                new Block("b1", "구역 b1", List.of(), 1, 20, 140, 300, 200, 40),
                new Block("b2", "구역 b2", List.of(), 1, 420, 150, 300, 180, 0));
        List<Element> elements = List.of(
                card(10, 130, 720, 220, null),
                card(20, 0, 800, 100, "b0"),
                card(20, 140, 300, 200, "b1"),
                card(420, 150, 300, 180, "b2"));

        List<Element> arranged = ReportPptxWriter.arrange(elements, blocks,
                List.of(List.of("b0"), List.of("b1", "b2")));

        // 고르는 창은 손대지 않은 장에도 화면의 줄을 그대로 보낸다 — 그때는 화면이 보여 준 자리 그대로다.
        assertThat(arranged).isEqualTo(elements);
    }

    @Test
    void columnsAreFilledEvenlySoTheSlideDoesNotEndHalfEmpty() {
        List<Element> cards = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            cards.add(box(20, i * 300, 260));      // 같은 카드 10장 — 세로 2960px
        }

        List<ReportPptxWriter.Page> columns = ReportPptxWriter.columns(cards, 1280);

        double tallest = columns.stream().mapToDouble(p -> p.viewBottom() - p.viewTop()).max().orElseThrow();
        double shortest = columns.stream().mapToDouble(p -> p.viewBottom() - p.viewTop()).min().orElseThrow();
        // 앞 칸부터 채우면 마지막 칸만 반쯤 빈다 — 카드 한 장 남짓(300)보다 크게 벌어지면 그 모양이다.
        assertThat(tallest - shortest).isLessThanOrEqualTo(320);
        // 가장 긴 칸이 슬라이드 높이(492pt)의 대부분을 쓴다 — 아래가 통째로 남지 않는다.
        assertThat(tallest * columns.get(0).scale()).isGreaterThan(492 * 0.8);
    }

    @Test
    void blocksPutOnOneRowStandSideBySide() {
        List<Block> blocks = List.of(
                block("b0", 20, 0, 400, 200, 0),
                block("b1", 20, 240, 400, 200, 40),
                block("b2", 20, 480, 400, 100, 40));
        List<Element> elements = List.of(
                card(20, 0, 400, 200, "b0"),
                card(20, 240, 400, 200, "b1"),
                card(20, 480, 400, 100, "b2"));

        List<Element> arranged = ReportPptxWriter.arrange(elements, blocks,
                List.of(List.of("b0", "b1"), List.of("b2")));

        // 한 줄에 둘을 담으면 왼→오른쪽으로 선다. 폭은 그대로 두고 간격만 벌린다 — 폭을 줄이면
        // 그 안의 글자만 제 크기로 남아 배치가 깨진다.
        assertThat(byBlock(arranged, "b0").x()).isEqualTo(20);
        assertThat(byBlock(arranged, "b0").y()).isEqualTo(0);
        assertThat(byBlock(arranged, "b1").x()).isEqualTo(20 + 400 + 40);
        assertThat(byBlock(arranged, "b1").y()).isEqualTo(0);
        assertThat(byBlock(arranged, "b1").w()).isEqualTo(400);
        // 다음 줄은 그 줄에서 가장 큰 높이 아래로 내려온다.
        assertThat(byBlock(arranged, "b2").x()).isEqualTo(20);
        assertThat(byBlock(arranged, "b2").y()).isEqualTo(240);
    }

    @Test
    void blocksLeftOutNeverReachTheFile() throws Exception {
        ChartSpec spec = new ChartSpec("bar", false, false, null, "top", 12d, List.of("A"),
                List.of(dataset("bar", "x", List.of(1d), false)));
        List<Block> blocks = List.of(block("b0", 0, 340, 0), block("b1", 380, 340, 40));

        try (XMLSlideShow ppt = reopen(layout(blocks, List.of(List.of("b1")),
                chartAt(spec, 20, "b0"), chartAt(spec, 400, "b1")))) {
            assertThat(ppt.getSlides()).hasSize(1);
            assertThat(ppt.getCharts()).hasSize(1);
        }
    }

    @Test
    void everyScreenBecomesItsOwnSlideInTheOrderSentWithItsOwnPicks() throws Exception {
        ChartSpec spec = new ChartSpec("bar", false, false, null, "top", 12d, List.of("A"),
                List.of(dataset("bar", "x", List.of(1d), false)));
        List<Block> blocks = List.of(block("b0", 0, 340, 0), block("b1", 380, 340, 40));
        ReportSlideLayout top = layout(blocks, List.of(List.of("b0"), List.of("b1")),
                chartAt(spec, 20, "b0"), chartAt(spec, 400, "b1"));
        // 모달 화면도 같은 구역 id 를 쓸 수 있다 — 고른 것은 그 장 안에서만 풀린다.
        ReportSlideLayout modal = layout(blocks, List.of(List.of("b1")),
                text(10, 30), chartAt(spec, 20, "b0"), chartAt(spec, 400, "b1"));

        byte[] file = writer.write(new ReportDeckLayout("여러 화면", List.of(top, modal))).content();

        try (XMLSlideShow ppt = new XMLSlideShow(new ByteArrayInputStream(file))) {
            assertThat(ppt.getSlides()).hasSize(2);
            assertThat(ppt.getSlides().get(0).getRelations().stream().filter(XSLFChart.class::isInstance)).hasSize(2);
            assertThat(ppt.getSlides().get(1).getRelations().stream().filter(XSLFChart.class::isInstance)).hasSize(1);
        }
    }

    // 화면 한 장의 상한은 장마다 걸려 한 요청이 100장 분의 일을 할 수 있었다 — 요청 전체의 합에도 상한이 있다.
    @Test
    void aDeckWhoseScreensEachFitButTogetherAreTooMuchIsRefusedBeforeAnythingIsDrawn() {
        List<Element> nearlyFull = new ArrayList<>();
        for (int i = 0; i < ReportPptxWriter.MAX_ELEMENTS - 1; i++) {
            nearlyFull.add(box(20, i, 10));
        }
        ReportSlideLayout screen = layout(nearlyFull.toArray(new Element[0]));
        assertThat(nearlyFull.size()).isLessThan(ReportPptxWriter.MAX_ELEMENTS);

        assertThatThrownBy(() -> writer.write(new ReportDeckLayout("큰 벌", List.of(screen, screen, screen, screen, screen))))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aDeckWithNoScreenIsRefused() {
        assertThatThrownBy(() -> writer.write(new ReportDeckLayout("빈 벌", List.of())))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void previewPlanAnswersWithSlotsThatPointAtTheSentList() {
        List<Block> blocks = List.of(block("b0", 0, 340, 0), block("b1", 380, 340, 40));

        ReportSlidePlan plan = writer.plan(layout(blocks, List.of(List.of("b1")),
                box(20, 0, 300, "b0"), box(20, 380, 300, "b1")));

        // 미리보기가 그리는 자리는 파일의 자리와 같은 판정에서 나온다 — 슬라이드도 16:9 그대로다.
        assertThat(plan.slideWidth()).isEqualTo(960);
        assertThat(plan.slideHeight()).isEqualTo(540);
        assertThat(plan.columns()).isEqualTo(1);
        // 뺀 b0 는 자리가 없고, 남은 자리는 <b>보낸 목록</b>의 1번을 가리킨다 — 화면은 빠진 것을 스스로
        // 셈하지 않고 자기 목록에서 그 자리를 꺼내 그린다.
        assertThat(plan.placements()).extracting(Placement::index).containsExactly(1);
        Placement slot = plan.placements().get(0);
        assertThat(slot.x()).isGreaterThanOrEqualTo(24);
        assertThat(slot.y()).isGreaterThanOrEqualTo(24);
        assertThat(slot.w()).isCloseTo(800 * slot.scale(), within(0.01));
    }

    // 2026-09-25 리뷰: 칸 나누기의 상한(옛 100장 거절)을 걷으면서 반복문을 멈출 것이 사라졌다. 좌표가
    // double 정밀도를 넘으면 자른 자리가 제자리라 빈 칸이 끝없이 쌓여 요청 하나가 quvi-data 를 OOM 으로 죽였다.
    @Test
    void coordinatesBeyondAnyScreenAreRefusedAndPaginationAlwaysMovesForward() {
        Element far = new Element("text", 20, 1e20, 400, 100_000, null, null, null, null,
                List.of(new TextRun("x", 16d, false, false, false, "#111827", null)), "left", false, null, null, null,
                null, null, null);
        assertThatThrownBy(() -> writer.plan(layout(far))).isInstanceOf(BusinessException.class);
        // 검증을 거치지 않는 안쪽 호출도 앞으로 못 나가면 멈춘다.
        assertThat(ReportPptxWriter.paginate(List.of(far), 60_000)).hasSizeLessThan(10);
    }

    // 2026-09-25 리뷰: 칸보다 긴 요소 하나(좁고 긴 차트 — 모달 화면에 흔하다)가 제 위 끝이 든 칸에 통째로
    // 그려져 슬라이드 아래로 넘쳤다. 화면 전체가 한 장에 든다는 약속이 그 요소에서 깨졌다.
    @Test
    void aSingleElementTallerThanAColumnStillFitsOnTheSlide() {
        Element tall = new Element("text", 20, 0, 200, 1000, null, null, null, null,
                List.of(new TextRun("x", 16d, false, false, false, "#111827", null)), "left", true, null, null, null,
                null, null, null);
        ReportSlidePlan plan = writer.plan(layout(tall));
        for (Placement p : plan.placements()) {
            assertThat(p.y() + p.h()).isLessThanOrEqualTo(plan.slideHeight() + 0.01);
        }
    }

    // 2026-09-25 리뷰: 배율 비교가 절대값(0.001)이라, 배율이 그보다 작아지는 아주 긴 화면에서 더 크게 담는
    // 칸 수를 버리고 한 칸으로 남았다.
    @Test
    void aVeryLongScreenStillPicksMoreColumnsWhenThatIsLarger() {
        List<Element> rows = new ArrayList<>();
        for (int i = 0; i < 4000; i++) rows.add(text(i * 200.0, 100));
        assertThat(ReportPptxWriter.columns(rows, 1280)).hasSizeGreaterThan(1);
    }

    private static Element byBlock(List<Element> elements, String blockId) {
        return elements.stream().filter(e -> blockId.equals(e.blockId())).findFirst().orElseThrow();
    }

    private static void assertNoCutCrosses(List<double[]> pages, List<double[]> blocks) {
        for (int i = 0; i < pages.size() - 1; i++) {
            double cut = pages.get(i)[1];
            assertThat(blocks).as("cut at %s", cut)
                    .noneMatch(b -> b[0] + 0.5 < cut && cut < b[1] - 0.5);
        }
    }

    private XMLSlideShow reopen(ReportSlideLayout layout) throws Exception {
        return new XMLSlideShow(new ByteArrayInputStream(writer.write(layout).content()));
    }

    private static List<XSLFPictureShape> pictures(XMLSlideShow ppt) {
        return ppt.getSlides().stream()
                .flatMap(s -> s.getShapes().stream())
                .filter(XSLFPictureShape.class::isInstance)
                .map(XSLFPictureShape.class::cast)
                .toList();
    }

    private static ReportSlideLayout layout(Element... elements) {
        return new ReportSlideLayout("테스트 보고서", 1280, 800, "#FFFFFF", List.of(elements), List.of(), List.of());
    }

    private static ReportSlideLayout layout(List<Block> blocks, List<List<String>> selection, Element... elements) {
        return new ReportSlideLayout("테스트 보고서", 1280, 800, "#FFFFFF", List.of(elements), blocks, selection);
    }

    private static Block block(String id, double y, double h, double gapBefore) {
        return block(id, 20, y, 800, h, gapBefore);
    }

    private static Block block(String id, double x, double y, double w, double h, double gapBefore) {
        // 위 끝이 같은 블록끼리 화면의 한 줄이다 — 담는 쪽은 보내온 줄 목록이 이 줄 그대로면 다시 쌓지 않는다.
        return new Block(id, "구역 " + id, List.of(), (int) y, x, y, w, h, gapBefore);
    }

    private static Element chart(ChartSpec spec, String image) {
        return new Element("chart", 40, 40, 600, 300, null, null, null, null,
                null, null, null, null, null, spec, image, null, null);
    }

    private static Element chartAt(ChartSpec spec, double y) {
        return chartAt(spec, y, null);
    }

    private static Element chartAt(ChartSpec spec, double y, String blockId) {
        return new Element("chart", 40, y, 600, 300, null, null, null, null,
                null, null, null, null, null, spec, null, blockId, null);
    }

    private static Element text(double y, double h) {
        return new Element("text", 20, y, 400, h, null, null, null, null,
                List.of(new TextRun("제목", 16d, true, false, false, "#111827", null)), "left", false, null, null, null,
                null, null, null);
    }

    private static Element box(double x, double y, double h) {
        return box(x, y, h, null);
    }

    private static Element box(double x, double y, double h, String blockId) {
        return card(x, y, 800, h, blockId);
    }

    private static Element card(double x, double y, double w, double h, String blockId) {
        return new Element("box", x, y, w, h, "#FFFFFF", "#E5E7EB", 1d, 8d,
                null, null, null, null, null, null, null, blockId, null);
    }

    private static ChartDataset dataset(String type, String label, List<Double> values, boolean secondary) {
        return new ChartDataset(type, label, values, null, "#3B4951", null, false, false, true, secondary, null);
    }
}
