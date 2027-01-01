package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportSlideLayout.ChartDataset;
import com.daquv.quvi.dto.report.ReportSlideLayout.ChartSpec;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.util.Units;
import org.apache.poi.xddf.usermodel.XDDFColor;
import org.apache.poi.xddf.usermodel.XDDFFillProperties;
import org.apache.poi.xddf.usermodel.XDDFLineProperties;
import org.apache.poi.xddf.usermodel.XDDFNoFillProperties;
import org.apache.poi.xddf.usermodel.XDDFShapeProperties;
import org.apache.poi.xddf.usermodel.XDDFSolidFillProperties;
import org.apache.poi.xddf.usermodel.chart.AxisCrossBetween;
import org.apache.poi.xddf.usermodel.chart.AxisCrosses;
import org.apache.poi.xddf.usermodel.chart.AxisOrientation;
import org.apache.poi.xddf.usermodel.chart.AxisPosition;
import org.apache.poi.xddf.usermodel.chart.BarDirection;
import org.apache.poi.xddf.usermodel.chart.BarGrouping;
import org.apache.poi.xddf.usermodel.chart.ChartTypes;
import org.apache.poi.xddf.usermodel.chart.Grouping;
import org.apache.poi.xddf.usermodel.chart.LegendPosition;
import org.apache.poi.xddf.usermodel.chart.MarkerStyle;
import org.apache.poi.xddf.usermodel.chart.RadarStyle;
import org.apache.poi.xddf.usermodel.chart.ScatterStyle;
import org.apache.poi.xddf.usermodel.chart.XDDFAreaChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFBarChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFCategoryAxis;
import org.apache.poi.xddf.usermodel.chart.XDDFChartAxis;
import org.apache.poi.xddf.usermodel.chart.XDDFChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFChartLegend;
import org.apache.poi.xddf.usermodel.chart.XDDFDataSource;
import org.apache.poi.xddf.usermodel.chart.XDDFDataSourcesFactory;
import org.apache.poi.xddf.usermodel.chart.XDDFDoughnutChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFLineChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFNumericalDataSource;
import org.apache.poi.xddf.usermodel.chart.XDDFRadarChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFScatterChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFValueAxis;
import org.apache.poi.xddf.usermodel.text.XDDFTextBody;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFChart;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.xmlbeans.XmlCursor;
import org.apache.xmlbeans.XmlException;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.drawingml.x2006.chart.CTBarChart;
import org.openxmlformats.schemas.drawingml.x2006.chart.CTDLbls;
import org.openxmlformats.schemas.drawingml.x2006.chart.CTMarker;
import org.openxmlformats.schemas.drawingml.x2006.chart.CTOverlap;
import org.openxmlformats.schemas.drawingml.x2006.main.CTTextParagraph;

import javax.xml.namespace.QName;
import java.awt.Color;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Chart.js 차트 한 장을 PPT 기본 차트로 옮긴다. 값은 차트에 딸린 워크북에도 쓰여 PowerPoint 의
 * "데이터 편집" 으로 고칠 수 있다 — 이미지로 넣지 않는 이유가 이것이다.
 */
final class ReportPptxChart {

    // ⛔ quvi-data 는 poi-ooxml-lite(쓰이는 스키마 타입만 추린 jar)를 쓴다. 속성 값을 쓰는 순간 그 타입의 스키마를
    // 찾는데, 없으면 SchemaTypeLoaderException 이다 — setMarkerSize·setFirstSliceAngle·setOverlap 이 그렇게
    // 깨졌다. 새 설정자를 쓰면 ReportPptxWriterTest 로 먼저 확인할 것.

    private static final Set<String> SUPPORTED = Set.of("bar", "line", "pie", "doughnut", "radar", "scatter");
    private static final Color GRID = new Color(0xE5, 0xE7, 0xEB);
    // Chart.js 기본 글자 크기(px). 화면 배율을 곱해 pt 로 쓴다.
    private static final double DEFAULT_FONT_PX = 12;

    private ReportPptxChart() {
    }

    /** 거짓이면 호출자가 이미지로 대신 넣는다 — 여기서 그리다 실패하면 빈 차트 틀이 슬라이드에 남는다. */
    static boolean supports(ChartSpec spec) {
        if (spec == null || spec.type() == null || !SUPPORTED.contains(spec.type())) return false;
        List<ChartDataset> datasets = datasets(spec);
        if (datasets.isEmpty()) return false;
        // PPT 원형은 고리 하나만 보인다 — 계열이 둘 이상이면 첫 것 말고는 슬라이드에서 사라진다.
        if ("pie".equals(spec.type()) && datasets.size() > 1) return false;
        if ("scatter".equals(spec.type())) {
            return datasets.stream().allMatch(ds -> ds.xs() != null && ds.xs().size() == ds.values().size());
        }
        return spec.labels() != null && !spec.labels().isEmpty();
    }

    static void draw(XMLSlideShow ppt, XSLFSlide slide, ChartSpec spec, Rectangle2D anchor, double scale) {
        XSLFChart chart = ppt.createChart();
        // ⛔ addChart 만 좌표를 EMU 로 받는다(다른 도형의 setAnchor 는 pt). pt 를 그대로 넘기면 차트가
        // 1pt 도 안 되는 크기로 들어가 PPT 에서 보이지 않는다.
        slide.addChart(chart, new Rectangle2D.Double(Units.toEMU(anchor.getX()), Units.toEMU(anchor.getY()),
                Units.toEMU(anchor.getWidth()), Units.toEMU(anchor.getHeight())));
        switch (spec.type()) {
            case "pie", "doughnut" -> plotPie(chart, spec);
            case "scatter" -> plotScatter(chart, spec);
            case "radar" -> plotRadar(chart, spec);
            default -> plotCategory(chart, spec, scale);
        }
        decorate(chart, spec, scale);
    }

    private static List<ChartDataset> datasets(ChartSpec spec) {
        if (spec.datasets() == null) return List.of();
        return spec.datasets().stream()
                .filter(Objects::nonNull)
                .filter(ds -> ds.values() != null && !ds.values().isEmpty())
                .toList();
    }

    // ── 막대 · 꺾은선 · 영역 (범주 축) ────────────────────────────────────────

    private static void plotCategory(XSLFChart chart, ChartSpec spec, double scale) {
        List<ChartDataset> datasets = datasets(spec);
        boolean horizontal = spec.horizontal() && "bar".equals(spec.type());
        XDDFDataSource<String> categories = categories(chart, spec.labels());
        int n = spec.labels().size();
        double valueFontSize = Math.max(1, (spec.fontSize() != null ? spec.fontSize() : DEFAULT_FONT_PX) * scale);

        XDDFCategoryAxis catAxis = chart.createCategoryAxis(horizontal ? AxisPosition.LEFT : AxisPosition.BOTTOM);
        XDDFValueAxis valAxis = chart.createValueAxis(horizontal ? AxisPosition.BOTTOM : AxisPosition.LEFT);
        valAxis.setCrossBetween(AxisCrossBetween.BETWEEN);
        gridlines(valAxis);
        if (horizontal) {
            // Chart.js 는 첫 범주를 위에 그리고 PPT 가로 막대는 아래에 그린다. 뒤집으면 값 축이 위로
            // 올라가므로 교차점도 반대편으로 옮긴다.
            catAxis.setOrientation(AxisOrientation.MAX_MIN);
            valAxis.setCrosses(AxisCrosses.MAX);
        }

        XDDFCategoryAxis catAxis2 = null;
        XDDFValueAxis valAxis2 = null;
        if (!horizontal && datasets.stream().anyMatch(ChartDataset::secondaryAxis)) {
            // 축이 셋 이상이면 POI 가 교차를 잡아주지 않는다 — 보조 축 한 쌍은 직접 묶는다.
            catAxis2 = chart.createCategoryAxis(AxisPosition.BOTTOM);
            catAxis2.setVisible(false);
            valAxis2 = chart.createValueAxis(AxisPosition.RIGHT);
            catAxis2.crossAxis(valAxis2);
            valAxis2.crossAxis(catAxis2);
            valAxis2.setCrosses(AxisCrosses.MAX);
            valAxis2.setCrossBetween(AxisCrossBetween.BETWEEN);
        }

        // 같은 종류·같은 축의 계열은 한 묶음이어야 누적·묶은 막대가 제대로 겹친다.
        for (boolean secondary : new boolean[]{false, true}) {
            XDDFCategoryAxis cat = secondary ? catAxis2 : catAxis;
            XDDFValueAxis val = secondary ? valAxis2 : valAxis;
            if (cat == null) continue;
            List<Integer> bars = new ArrayList<>();
            List<Integer> lines = new ArrayList<>();
            List<Integer> areas = new ArrayList<>();
            for (int i = 0; i < datasets.size(); i++) {
                ChartDataset ds = datasets.get(i);
                if (ds.secondaryAxis() != secondary && !horizontal) continue;
                String type = ds.type() == null ? spec.type() : ds.type();
                if (horizontal || "bar".equals(type)) bars.add(i);
                else if (ds.fill()) areas.add(i);
                else lines.add(i);
            }
            if (!bars.isEmpty()) {
                XDDFBarChartData bar = (XDDFBarChartData) chart.createData(ChartTypes.BAR, cat, val);
                bar.setVaryColors(false);
                bar.setBarDirection(horizontal ? BarDirection.BAR : BarDirection.COL);
                bar.setBarGrouping(spec.stacked() ? BarGrouping.STACKED : BarGrouping.CLUSTERED);
                if (spec.stacked()) overlapFully(chart);
                bar.setGapWidth(60);
                for (int i : bars) {
                    ChartDataset ds = datasets.get(i);
                    XDDFBarChartData.Series s =
                            (XDDFBarChartData.Series) addSeries(chart, bar, categories, ds, i + 1, n);
                    s.setFillProperties(solid(ds.color()));
                    pointColors(s, ds.colors(), false);
                    writeValues(ds, spec.stacked() ? "ctr" : "outEnd", valueFontSize, s.getCTBarSer()::addNewDLbls);
                }
                chart.plot(bar);
            }
            if (!areas.isEmpty()) {
                XDDFAreaChartData area = (XDDFAreaChartData) chart.createData(ChartTypes.AREA, cat, val);
                area.setVaryColors(false);
                area.setGrouping(spec.stacked() ? Grouping.STACKED : Grouping.STANDARD);
                for (int i : areas) {
                    ChartDataset ds = datasets.get(i);
                    XDDFChartData.Series s = addSeries(chart, area, categories, ds, i + 1, n);
                    // 겹친 영역은 화면처럼 비쳐 보여야 뒤 계열이 가려지지 않는다. 누적이면 겹칠 일이 없다.
                    s.setFillProperties(solid(spec.stacked() ? ds.color() : tint(ds.color(), 0.35)));
                    s.setLineProperties(line(ds.color(), 1.5));
                }
                chart.plot(area);
            }
            if (!lines.isEmpty()) {
                XDDFLineChartData lineData = (XDDFLineChartData) chart.createData(ChartTypes.LINE, cat, val);
                lineData.setVaryColors(false);
                lineData.setGrouping(spec.stacked() ? Grouping.STACKED : Grouping.STANDARD);
                for (int i : lines) {
                    ChartDataset ds = datasets.get(i);
                    XDDFLineChartData.Series s =
                            (XDDFLineChartData.Series) addSeries(chart, lineData, categories, ds, i + 1, n);
                    s.setLineProperties(line(ds.color(), 2.25));
                    s.setSmooth(ds.smooth());
                    s.setMarkerStyle(ds.markers() ? MarkerStyle.CIRCLE : MarkerStyle.NONE);
                    if (ds.markers()) colorMarker(s.getCTLineSer().getMarker(), ds.color());
                    writeValues(ds, "t", valueFontSize, s.getCTLineSer()::addNewDLbls);
                }
                chart.plot(lineData);
            }
        }
    }

    // 누적 막대는 계열이 100% 겹쳐야 한 막대로 쌓인다. setOverlap 은 lite jar 에 없는 스키마 타입
    // (STOverlapPercent)을 요구해 깨지므로, 값을 속성 글자로 직접 쓴다 — 글자는 타입 검사를 거치지 않는다.
    private static void overlapFully(XSLFChart chart) {
        for (CTBarChart ct : chart.getCTChart().getPlotArea().getBarChartList()) {
            CTOverlap overlap = ct.isSetOverlap() ? ct.getOverlap() : ct.addNewOverlap();
            try (XmlCursor cursor = overlap.newCursor()) {
                cursor.setAttributeText(new QName("val"), "100");
            }
        }
    }

    // ── 원형 · 도넛 ───────────────────────────────────────────────────────────

    private static void plotPie(XSLFChart chart, ChartSpec spec) {
        List<ChartDataset> datasets = datasets(spec);
        XDDFDataSource<String> categories = categories(chart, spec.labels());
        int n = spec.labels().size();
        boolean doughnut = "doughnut".equals(spec.type());
        XDDFChartData data = chart.createData(doughnut ? ChartTypes.DOUGHNUT : ChartTypes.PIE, null, null);
        data.setVaryColors(true);
        if (doughnut) {
            XDDFDoughnutChartData d = (XDDFDoughnutChartData) data;
            d.setHoleSize(50);
        }
        for (int i = 0; i < datasets.size(); i++) {
            ChartDataset ds = datasets.get(i);
            XDDFChartData.Series s = addSeries(chart, data, categories, ds, i + 1, n);
            pointColors(s, ds.colors(), true);
        }
        chart.plot(data);
    }

    // ── 방사형 ───────────────────────────────────────────────────────────────

    private static void plotRadar(XSLFChart chart, ChartSpec spec) {
        List<ChartDataset> datasets = datasets(spec);
        XDDFDataSource<String> categories = categories(chart, spec.labels());
        int n = spec.labels().size();
        XDDFCategoryAxis catAxis = chart.createCategoryAxis(AxisPosition.BOTTOM);
        XDDFValueAxis valAxis = chart.createValueAxis(AxisPosition.LEFT);
        gridlines(valAxis);
        boolean filled = datasets.stream().anyMatch(ChartDataset::fill);
        XDDFRadarChartData radar = (XDDFRadarChartData) chart.createData(ChartTypes.RADAR, catAxis, valAxis);
        radar.setVaryColors(false);
        radar.setStyle(filled ? RadarStyle.FILLED : RadarStyle.MARKER);
        for (int i = 0; i < datasets.size(); i++) {
            ChartDataset ds = datasets.get(i);
            XDDFChartData.Series s = addSeries(chart, radar, categories, ds, i + 1, n);
            if (filled) s.setFillProperties(solid(tint(ds.color(), 0.35)));
            s.setLineProperties(line(ds.color(), 2));
        }
        chart.plot(radar);
    }

    // ── 분산형 ───────────────────────────────────────────────────────────────

    private static void plotScatter(XSLFChart chart, ChartSpec spec) {
        List<ChartDataset> datasets = datasets(spec);
        XDDFValueAxis xAxis = chart.createValueAxis(AxisPosition.BOTTOM);
        XDDFValueAxis yAxis = chart.createValueAxis(AxisPosition.LEFT);
        yAxis.setCrossBetween(AxisCrossBetween.MIDPOINT_CATEGORY);
        gridlines(yAxis);
        XDDFScatterChartData scatter = (XDDFScatterChartData) chart.createData(ChartTypes.SCATTER, xAxis, yAxis);
        scatter.setVaryColors(false);
        scatter.setStyle(ScatterStyle.MARKER);
        for (int i = 0; i < datasets.size(); i++) {
            ChartDataset ds = datasets.get(i);
            int n = ds.values().size();
            // 계열마다 x 값이 달라서 워크북에 x·y 두 칸씩 쓴다.
            int xCol = i * 2;
            int yCol = xCol + 1;
            XDDFNumericalDataSource<Double> xs = XDDFDataSourcesFactory.fromArray(
                    ds.xs().toArray(Double[]::new), chart.formatRange(new CellRangeAddress(1, n, xCol, xCol)), xCol);
            XDDFNumericalDataSource<Double> ys = XDDFDataSourcesFactory.fromArray(
                    ds.values().toArray(Double[]::new), chart.formatRange(new CellRangeAddress(1, n, yCol, yCol)), yCol);
            XDDFScatterChartData.Series s = (XDDFScatterChartData.Series) scatter.addSeries(xs, ys);
            String label = seriesLabel(ds, i);
            s.setTitle(label, chart.setSheetTitle(label, yCol));
            s.setSmooth(false);
            s.setLineProperties(new XDDFLineProperties(new XDDFNoFillProperties()));
            s.setMarkerStyle(MarkerStyle.CIRCLE);
            colorMarker(s.getCTScatterSer().getMarker(), ds.color());
        }
        chart.plot(scatter);
        // POI 는 x 값도 범주처럼 글자로 워크북에 쓴다. 그대로 두면 "데이터 편집" 뒤 x 가 1,2,3… 순번이 된다.
        XSSFSheet sheet = sheet(chart);
        for (int i = 0; i < datasets.size(); i++) {
            List<Double> xs = datasets.get(i).xs();
            for (int j = 0; j < xs.size(); j++) {
                if (xs.get(j) == null) continue;
                XSSFRow row = sheet.getRow(j + 1) == null ? sheet.createRow(j + 1) : sheet.getRow(j + 1);
                row.createCell(i * 2).setCellValue(xs.get(j));
            }
        }
    }

    private static XSSFSheet sheet(XSLFChart chart) {
        try {
            return chart.getWorkbook().getSheetAt(0);
        } catch (IOException | InvalidFormatException e) {
            throw new IllegalStateException("차트 워크북을 열 수 없습니다", e);
        }
    }

    // ── 공통 ─────────────────────────────────────────────────────────────────

    private static XDDFDataSource<String> categories(XSLFChart chart, List<String> labels) {
        String[] values = labels.stream().map(l -> l == null ? "" : l).toArray(String[]::new);
        return XDDFDataSourcesFactory.fromArray(values,
                chart.formatRange(new CellRangeAddress(1, values.length, 0, 0)), 0);
    }

    /** 값 개수를 범주 수에 맞춘다 — 모자라면 빈칸, 넘치면 버린다. 어긋나면 워크북 범위와 캐시가 갈린다. */
    private static XDDFChartData.Series addSeries(XSLFChart chart, XDDFChartData data,
                                                  XDDFDataSource<String> categories,
                                                  ChartDataset ds, int col, int n) {
        Double[] values = new Double[n];
        for (int i = 0; i < n && i < ds.values().size(); i++) {
            values[i] = ds.values().get(i);
        }
        XDDFNumericalDataSource<Double> source = XDDFDataSourcesFactory.fromArray(values,
                chart.formatRange(new CellRangeAddress(1, n, col, col)), col);
        XDDFChartData.Series s = data.addSeries(categories, source);
        String label = seriesLabel(ds, col - 1);
        s.setTitle(label, chart.setSheetTitle(label, col));
        return s;
    }

    private static String seriesLabel(ChartDataset ds, int index) {
        return ds.label() == null || ds.label().isBlank() ? "계열 " + (index + 1) : ds.label();
    }

    private static void pointColors(XDDFChartData.Series s, List<String> colors, boolean separators) {
        if (colors == null) return;
        for (int j = 0; j < colors.size(); j++) {
            if (colors.get(j) == null) continue;
            var point = s.getDataPoint(j);
            point.setFillProperties(solid(colors.get(j)));
            if (separators) point.setLineProperties(line("#FFFFFF", 1));
        }
    }

    private static void colorMarker(CTMarker marker, String color) {
        if (marker == null || color == null) return;
        XDDFShapeProperties props = new XDDFShapeProperties(marker.isSetSpPr() ? marker.getSpPr() : marker.addNewSpPr());
        props.setFillProperties(solid(color));
        props.setLineProperties(line(color, 0.75));
    }

    private static void gridlines(XDDFValueAxis axis) {
        XDDFSolidFillProperties fill = new XDDFSolidFillProperties(rgb(GRID));
        XDDFLineProperties lp = new XDDFLineProperties(fill);
        lp.setWidth(0.75);
        axis.getOrAddMajorGridProperties().setLineProperties(lp);
    }

    private static void decorate(XSLFChart chart, ChartSpec spec, double scale) {
        double fontSize = Math.max(1, (spec.fontSize() != null ? spec.fontSize() : DEFAULT_FONT_PX) * scale);
        if (spec.title() != null && !spec.title().isBlank()) {
            chart.setTitleText(spec.title());
            chart.setTitleOverlay(false);
            var props = chart.getTitle().getOrAddTextProperties();
            props.setFontSize(fontSize * 1.15);
            props.setBold(true);
        } else {
            // 지우지 않으면 PowerPoint 가 계열 이름으로 제목을 지어 붙인다.
            chart.setAutoTitleDeleted(true);
        }

        String legend = spec.legend();
        if (legend != null && !"none".equals(legend)) {
            XDDFChartLegend lg = chart.getOrAddLegend();
            lg.setPosition(switch (legend) {
                case "bottom" -> LegendPosition.BOTTOM;
                case "left" -> LegendPosition.LEFT;
                case "right" -> LegendPosition.RIGHT;
                default -> LegendPosition.TOP;
            });
            lg.setOverlay(false);
            XDDFTextBody body = new XDDFTextBody(lg);
            body.initialize().addDefaultRunProperties().setFontSize(fontSize);
            // initialize 가 빈 글 조각을 하나 넣는데, 서식 전용 자리(txPr)에 글이 있으면 PowerPoint 가 복구를 요구한다.
            CTTextParagraph paragraph = body.getXmlObject().getPArray(0);
            while (paragraph.sizeOfRArray() > 0) paragraph.removeR(0);
            lg.setTextBody(body);
        }

        for (XDDFChartAxis axis : chart.getAxes()) {
            axis.getOrAddTextProperties().setFontSize(fontSize);
        }

        // 차트 영역은 비워 둔다 — 화면에서 차트는 카드 배경 위에 그려져 있다.
        XDDFShapeProperties area = chart.getOrAddShapeProperties();
        area.setFillProperties(new XDDFNoFillProperties());
        area.setLineProperties(new XDDFLineProperties(new XDDFNoFillProperties()));
    }

    // ── 막대·점 곁의 값 ───────────────────────────────────────────────────────

    /**
     * 화면이 적어 둔 값을 데이터 레이블로 단다. 값을 그대로 적은 글이면 표시 형식으로 옮겨 "데이터 편집" 을 따라가게 하고,
     * 단위를 바꿔 적은 글(1.2만)은 표시 형식으로 낼 수 없어 글 그대로 단다.
     */
    private static void writeValues(ChartDataset ds, String position, double fontSize, Supplier<CTDLbls> into) {
        if (ds.valueTexts() == null || ds.valueTexts().stream().noneMatch(Objects::nonNull)) return;
        String size = String.valueOf(Math.max(100, Math.round(fontSize * 100)));
        String style = "<a:bodyPr/><a:p><a:pPr><a:defRPr sz=\"" + size + "\"/></a:pPr>";
        String shown = "<c:dLblPos val=\"" + position + "\"/><c:showLegendKey val=\"0\"/><c:showVal val=\"%d\"/><c:showCatName val=\"0\"/>"
                + "<c:showSerName val=\"0\"/><c:showPercent val=\"0\"/><c:showBubbleSize val=\"0\"/>";
        String format = plainFormat(ds);
        StringBuilder labels = new StringBuilder();
        if (format == null) {
            for (int i = 0; i < ds.valueTexts().size() && i < ds.values().size(); i++) {
                String text = ds.valueTexts().get(i);
                if (text == null || ds.values().get(i) == null) continue;
                labels.append("<c:dLbl><c:idx val=\"").append(i).append("\"/><c:tx><c:rich>").append(style).append("<a:r><a:rPr sz=\"")
                        .append(size).append("\"/><a:t>").append(escapeXml(text)).append("</a:t></a:r></a:p></c:rich></c:tx>")
                        .append(shown.formatted(1)).append("</c:dLbl>");
            }
        } else {
            labels.append("<c:numFmt formatCode=\"").append(format).append("\" sourceLinked=\"0\"/>");
        }
        labels.append("<c:txPr>").append(style).append("<a:endParaRPr lang=\"ko-KR\"/></a:p></c:txPr>").append(shown.formatted(format == null ? 0 : 1));
        try {
            into.get().set(XmlObject.Factory.parse("<xml-fragment xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\""
                    + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">" + labels + "</xml-fragment>"));
        } catch (XmlException e) {
            throw new IllegalStateException("차트의 값 글을 쓸 수 없습니다", e);
        }
    }

    /** 모든 값이 천 단위 쉼표와 같은 소수 자리로만 적혔으면 그 표시 형식, 아니면 null. */
    private static String plainFormat(ChartDataset ds) {
        int digits = -1;
        for (int i = 0; i < ds.values().size(); i++) {
            Double value = ds.values().get(i);
            if (value == null) continue;
            String text = i < ds.valueTexts().size() ? ds.valueTexts().get(i) : null;
            if (text == null) return null;
            int point = text.indexOf('.');
            int own = point < 0 ? 0 : text.length() - point - 1;
            if (digits >= 0 && own != digits) return null;
            digits = own;
            if (own > 10 || !String.format(Locale.ROOT, "%,." + own + "f", value).equals(text)) return null;
        }
        return digits < 0 ? null : digits == 0 ? "#,##0" : "#,##0." + "0".repeat(digits);
    }

    private static String escapeXml(String text) {
        // 제어 문자는 XML 에 설 수 없다.
        return text.replaceAll("\\p{Cntrl}", " ").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static XDDFFillProperties solid(String css) {
        return new XDDFSolidFillProperties(rgb(opaque(css)));
    }

    // XDDFColor.from(int,int,int) 는 scRGB(백분율 단위)를 만든다 — 0~255 를 넣으면 거의 검정이 된다. 16진 sRGB 로 쓴다.
    private static XDDFColor rgb(Color c) {
        return XDDFColor.from(new byte[]{(byte) c.getRed(), (byte) c.getGreen(), (byte) c.getBlue()});
    }

    private static XDDFLineProperties line(String css, double width) {
        XDDFLineProperties lp = new XDDFLineProperties(solid(css));
        lp.setWidth(width);
        return lp;
    }

    // 차트 계열 색에는 투명도를 싣지 않는다 — 흰 바탕에 섞은 색으로 바꿔 화면에서 보이던 색을 낸다.
    private static Color opaque(String css) {
        Color c = ReportPptxWriter.color(css);
        if (c == null) return new Color(0x3B, 0x49, 0x51);
        return tint(c, c.getAlpha() / 255.0);
    }

    private static String tint(String css, double alpha) {
        Color c = opaque(css);
        Color t = tint(c, alpha);
        return String.format("#%02X%02X%02X", t.getRed(), t.getGreen(), t.getBlue());
    }

    private static Color tint(Color c, double alpha) {
        return new Color(
                (int) Math.round(c.getRed() * alpha + 255 * (1 - alpha)),
                (int) Math.round(c.getGreen() * alpha + 255 * (1 - alpha)),
                (int) Math.round(c.getBlue() * alpha + 255 * (1 - alpha)));
    }
}
