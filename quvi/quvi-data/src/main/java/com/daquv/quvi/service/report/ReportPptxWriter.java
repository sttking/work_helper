package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ReportDeckLayout;
import com.daquv.quvi.dto.report.ReportSlideLayout;
import com.daquv.quvi.dto.report.ReportSlideLayout.Block;
import com.daquv.quvi.dto.report.ReportSlideLayout.Element;
import com.daquv.quvi.dto.report.ReportSlideLayout.Gradient;
import com.daquv.quvi.dto.report.ReportSlideLayout.GradientStop;
import com.daquv.quvi.dto.report.ReportSlideLayout.TableCell;
import com.daquv.quvi.dto.report.ReportSlideLayout.TableRow;
import com.daquv.quvi.dto.report.ReportSlideLayout.TextRun;
import com.daquv.quvi.dto.report.ReportSlidePlan;
import com.daquv.quvi.dto.report.ReportSlidePlan.Placement;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.common.usermodel.fonts.FontGroup;
import org.apache.poi.sl.usermodel.Insets2D;
import org.apache.poi.sl.usermodel.PictureData.PictureType;
import org.apache.poi.sl.usermodel.ShapeType;
import org.apache.poi.sl.usermodel.TableCell.BorderEdge;
import org.apache.poi.sl.usermodel.TextParagraph.TextAlign;
import org.apache.poi.sl.usermodel.TextShape.TextAutofit;
import org.apache.poi.sl.usermodel.VerticalAlignment;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFAutoShape;
import org.apache.poi.xslf.usermodel.XSLFPictureData;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;
import org.apache.poi.xslf.usermodel.XSLFTextRun;
import org.openxmlformats.schemas.drawingml.x2006.main.CTGeomGuide;
import org.openxmlformats.schemas.drawingml.x2006.main.CTGradientFillProperties;
import org.openxmlformats.schemas.drawingml.x2006.main.CTGradientStop;
import org.openxmlformats.schemas.drawingml.x2006.main.CTGradientStopList;
import org.openxmlformats.schemas.drawingml.x2006.main.CTPresetGeometry2D;
import org.openxmlformats.schemas.drawingml.x2006.main.CTSRgbColor;
import org.openxmlformats.schemas.drawingml.x2006.main.CTShapeProperties;
import org.openxmlformats.schemas.presentationml.x2006.main.CTShape;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 보고서 화면 배치를 <b>화면마다</b> 16:9 슬라이드 한 장으로 만든다(최상위 화면·상세 화면·모달·페이지가 각각 한 장). 화면을 그림 한 장으로 찍지 않고
 * 도형·글상자·표·기본 차트로 하나씩 옮긴다 — PPT 에서 고칠 수 있어야 해서다.
 *
 * <p>세로로 긴 화면을 그대로 줄이면 16:9 가운데에 가는 띠 하나가 되므로, 요소 경계(표는 행)에서 잘라
 * 왼→오른쪽 칸으로 나란히 세운다. 칸을 늘리면 세로가 줄어 크게 담기고 가로는 좁아지므로, 배율이 가장
 * 큰 칸 수를 고른다. 읽는 순서는 화면 위→아래가 아니라 칸 왼→오른쪽이 된다.
 *
 * <p>사람이 구역을 빼거나 옮겼으면 그 선택대로 다시 쌓은 뒤 칸에 담는다 — 손대지 않은 장은
 * 화면 그대로다.
 */
@Slf4j
@Component
public class ReportPptxWriter {

    public static final String CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.presentationml.presentation";

    // 와이드 16:9 (13.333in × 7.5in) 를 pt 로.
    private static final double SLIDE_W = 960;
    private static final double SLIDE_H = 540;
    private static final double MARGIN = 24;
    // 보고서가 배포 글꼴을 부르지 않은 글자의 글꼴. 화면 기본 글꼴은 PowerPoint 에 없을 수 있어 한글이 깨지지 않는 것으로 둔다.
    // 배포 글꼴은 이름만 실린다 — 파일을 연 PC 에 그 글꼴이 없으면 PowerPoint 가 대신 글꼴로 그린다.
    private static final String FONT = "맑은 고딕";
    // 칸 사이 여백. 배율과 무관하게 칸 경계가 보여야 해서 슬라이드 단위로 둔다.
    private static final double COLUMN_GAP = 16;
    // 칸을 이보다 늘려 봐야 한 칸이 글자 폭 아래로 좁아진다 — 배율 탐색의 상한.
    static final int MAX_COLUMNS = 8;
    // 화면에 블록 사이 간격이 하나도 없을 때 쓸 최소 간격(화면 px). 0 이면 나란히 세운 카드가 맞붙는다.
    private static final double MIN_BLOCK_GAP = 16;
    private static final double EPS = 0.5;
    // 받는 화면의 상한. 좌표·개수는 브라우저가 보낸 값이라 그대로 믿으면 요청 하나가 칸 나누기를 끝없이
    // 돌리거나(좌표가 double 정밀도를 넘으면 자른 자리가 제자리다) 수십 초 CPU 를 쓴다. 실제 보고서 화면은
    // 이 값들보다 한참 작다 — 표의 행은 표 안에 들어 있어 요소 수에 세지 않는다.
    static final double MAX_COORD = 1_000_000;
    static final int MAX_ELEMENTS = 5_000;
    static final int MAX_ROWS = 20_000;
    static final int MAX_DECK_SLIDES = 100;
    // 위 상한은 화면 한 장의 것이다 — 한 요청이 100장을 실으면 그 100배의 일을 하므로, 요청 전체의 합에도 상한을 둔다.
    static final int MAX_DECK_ELEMENTS = 20_000;
    static final int MAX_DECK_ROWS = 100_000;
    // 줄바꿈을 끈 글상자에 주는 여유 폭(화면에서 잰 글자 폭 대비). PPT 글꼴이 화면 글꼴보다 넓어
    // 딱 맞는 폭으로 실으면, 줄바꿈을 껐는데도 접는 뷰어에서 마지막 낱말이 아래 글 위로 떨어진다.
    // 글상자는 테두리·채움이 없어 넓혀도 화면에 드러나지 않는다.
    private static final double NO_WRAP_SLACK = 0.35;

    public record Deck(String filename, byte[] content) {
    }

    public Deck write(ReportSlideLayout layout) {
        return write(new ReportDeckLayout(layout == null ? null : layout.title(), layout == null ? null : List.of(layout)));
    }

    public Deck write(ReportDeckLayout deck) {
        List<ReportSlideLayout> slides = deck == null || deck.slides() == null ? List.of()
                : deck.slides().stream().filter(Objects::nonNull).toList();
        if (slides.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "PPT 에 담을 화면을 하나 이상 골라주세요.");
        }
        if (slides.size() > MAX_DECK_SLIDES) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "한 번에 담을 수 있는 화면은 " + MAX_DECK_SLIDES + "장까지입니다.");
        }
        // 모든 장을 먼저 검증한다 — 마지막 장이 잘못이면 앞 장을 다 그린 뒤에야 거절하던 일을 없애고, 요청 전체의 합 상한을 건다.
        int elements = 0;
        int rows = 0;
        for (ReportSlideLayout layout : slides) {
            elements += layout.elements() == null ? 0 : layout.elements().size();
            rows += rowsOf(layout);
        }
        if (elements > MAX_DECK_ELEMENTS || rows > MAX_DECK_ROWS) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "화면이 너무 많거나 복잡해 PPT 로 담을 수 없습니다.");
        }
        List<List<Sourced>> arrangedSlides = new ArrayList<>(slides.size());
        for (ReportSlideLayout layout : slides) {
            arrangedSlides.add(prepared(layout));
        }
        try (XMLSlideShow ppt = new XMLSlideShow(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ppt.setPageSize(new Dimension((int) SLIDE_W, (int) SLIDE_H));
            for (int i = 0; i < slides.size(); i++) {
                drawSlide(ppt, slides.get(i), arrangedSlides.get(i));
            }
            ppt.write(out);
            return new Deck(filename(deck.title()), out.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int rowsOf(ReportSlideLayout layout) {
        int rows = 0;
        if (layout.elements() != null) {
            for (Element e : layout.elements()) {
                if (e != null && e.rows() != null) rows += e.rows().size();
            }
        }
        return rows;
    }

    private void drawSlide(XMLSlideShow ppt, ReportSlideLayout layout, List<Sourced> prepared) {
        List<Element> arranged = prepared.stream().map(Sourced::element).toList();
        List<Page> columns = columns(arranged, layout.width());
        Color background = color(layout.background());
        XSLFSlide slide = ppt.createSlide();
        if (background != null && !Color.WHITE.equals(background)) {
            XSLFAutoShape bg = slide.createAutoShape();
            bg.setShapeType(ShapeType.RECT);
            bg.setAnchor(new Rectangle2D.Double(0, 0, SLIDE_W, SLIDE_H));
            bg.setFillColor(background);
        }
        for (Page p : columns) {
            // 문서 순서(부모 → 자식)가 곧 겹침 순서다 — 카드 배경이 그 위의 글·차트보다 먼저 깔린다.
            for (Element e : arranged) {
                draw(ppt, slide, e, p);
            }
        }
    }

    /**
     * 파일을 만들지 않고 자리만 낸다 — 고르는 창의 미리보기. 다시 쌓기·칸 나누기·배율은 {@link #write}
     * 와 같은 코드를 타므로, 미리보기와 파일이 갈릴 수 있는 규칙은 없다.
     *
     * <p>돌려주는 {@code index} 는 <b>보낸 목록</b>의 자리다 — 화면은 빠진 요소를 스스로 셈하지 않고
     * 자기 목록에서 그 자리를 꺼내 그린다.
     */
    public ReportSlidePlan plan(ReportSlideLayout layout) {
        List<Sourced> sourced = prepared(layout);
        List<Page> columns = columns(sourced.stream().map(Sourced::element).toList(), layout.width());
        List<Placement> placements = new ArrayList<>();
        for (Page p : columns) {
            for (Sourced s : sourced) {
                Spot spot = place(s.element(), p);
                if (spot == null) continue;
                Rectangle2D r = spot.rect();
                placements.add(new Placement(s.index(), r.getX(), r.getY(), r.getWidth(), r.getHeight(), p.scale()));
            }
        }
        return new ReportSlidePlan(SLIDE_W, SLIDE_H, columns.size(), placements);
    }

    /** 다시 쌓은 요소와 그것이 <b>보낸 목록</b>의 몇 번째였는지. 미리보기가 자기 목록과 맞추는 끈이다. */
    record Sourced(int index, Element element) {
    }

    /** 그릴 수 있는 것만 남기고(크기 없는 요소는 뺀다) 고른 대로 다시 쌓는다. */
    private static List<Sourced> prepared(ReportSlideLayout layout) {
        if (layout == null || !(layout.width() > 0)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "보고서 화면을 읽지 못했습니다.");
        }
        List<Element> all = layout.elements() == null ? List.of() : layout.elements();
        if (all.size() > MAX_ELEMENTS) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "화면이 너무 복잡해 PPT 로 담을 수 없습니다.");
        }
        List<Sourced> kept = new ArrayList<>();
        int rows = 0;
        for (int i = 0; i < all.size(); i++) {
            Element e = all.get(i);
            if (e == null || e.kind() == null || !(e.w() > 0) || !(e.h() > 0)) continue;
            if (!sane(e.x(), e.y(), e.w(), e.h())) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "보고서 화면을 읽지 못했습니다.");
            }
            if (e.rows() != null) {
                for (TableRow r : e.rows()) {
                    if (r == null || !sane(0, r.y(), 0, r.h())) {
                        throw new BusinessException(ExceptionMessage.INVALID_INPUT, "보고서 화면을 읽지 못했습니다.");
                    }
                }
                rows += e.rows().size();
            }
            kept.add(new Sourced(i, e));
        }
        if (rows > MAX_ROWS) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "화면이 너무 복잡해 PPT 로 담을 수 없습니다.");
        }
        return arrangeSourced(kept, layout.blocks(), layout.selection());
    }

    private static boolean sane(double... values) {
        for (double v : values) {
            if (!Double.isFinite(v) || Math.abs(v) > MAX_COORD) return false;
        }
        return true;
    }

    /**
     * 슬라이드 한 장 위의 칸 하나. 위 끝이 own 구간에 든 요소가 이 칸 것이고, view 구간이 칸에 비친다
     * (view 는 own 에서 앞뒤 빈 공간을 걷어낸 것). own 구간은 칸끼리 이어 붙어 화면 전체를 덮는다.
     */
    record Page(double ownTop, double ownBottom, double viewTop, double viewBottom, double scale,
                double offsetX, double offsetY) {
        boolean owns(double y) {
            return y >= ownTop - EPS && y < ownBottom - EPS;
        }

        Rectangle2D rect(double x, double y, double w, double h) {
            return new Rectangle2D.Double(offsetX + x * scale, offsetY + (y - viewTop) * scale, w * scale, h * scale);
        }
    }

    /**
     * 고른 블록만 고른 대로 다시 쌓는다 — 선택은 <b>줄의 목록</b>이라, 한 줄에 둘 이상이면 그것들은 왼→
     * 오른쪽으로 나란히 선다. 뺀 블록이 남긴 빈자리는 없어지고, 줄 위 여백은 그 줄 첫 블록을 따라간다.
     * 선택이 없거나 화면에서 읽은 줄(블록의 {@code row}) 그대로면 화면 그대로다 — 사람이 빼거나 옮기기 전까지
     * 장은 화면이 보여 준 자리에 놓인다.
     *
     * <p>나란히 세울 때 블록의 폭은 그대로 둔다 — 폭을 줄이면 그 안의 글자만 제 크기로 남아 배치가
     * 깨진다. 대신 줄이 넓어진 만큼 한 장에 담기는 배율이 작아진다(칸 나누기가 그 값을 정한다).
     *
     * <p>어느 블록에도 온전히 들지 않은 요소(여러 블록에 걸친 배경)는 화면 전체를 감싼 것만 새 크기로
     * 늘려 살리고 나머지는 버린다 — 걸쳐 있던 블록이 흩어지면 놓일 자리가 없다.
     */
    static List<Element> arrange(List<Element> elements, List<Block> blocks, List<List<String>> selection) {
        List<Sourced> sourced = new ArrayList<>(elements.size());
        for (int i = 0; i < elements.size(); i++) {
            sourced.add(new Sourced(i, elements.get(i)));
        }
        return arrangeSourced(sourced, blocks, selection).stream().map(Sourced::element).toList();
    }

    private static List<Sourced> arrangeSourced(List<Sourced> elements, List<Block> blocks,
                                                List<List<String>> selection) {
        if (selection == null || selection.isEmpty() || blocks == null || blocks.isEmpty()) return elements;
        Map<String, Block> byId = new LinkedHashMap<>();
        for (Block b : blocks) {
            if (b != null && b.id() != null) byId.putIfAbsent(b.id(), b);
        }
        List<List<Block>> rows = new ArrayList<>();
        Set<String> taken = new LinkedHashSet<>();
        for (List<String> row : selection) {
            if (row == null) continue;
            List<Block> line = new ArrayList<>();
            for (String id : row) {
                Block b = byId.get(id);
                // 같은 블록이 두 자리를 차지할 수는 없다 — 먼저 나온 자리가 이긴다.
                if (b != null && taken.add(id)) line.add(b);
            }
            if (!line.isEmpty()) rows.add(line);
        }
        if (rows.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "PPT 에 담을 구역을 하나 이상 골라주세요.");
        }
        // 고르는 창은 손대지 않은 장에도 선택을 보낸다 — 화면에서 읽은 줄 그대로면 다시 쌓지 않는다. 다시 쌓으면
        // 줄 안 블록이 왼쪽부터 한 간격으로 붙고, 화면 전체를 감싸지 않은 걸친 배경은 사라진다.
        if (asCaptured(rows, byId.values())) return elements;

        double base = byId.values().stream().mapToDouble(Block::y).min().orElse(0);
        double left = byId.values().stream().mapToDouble(Block::x).min().orElse(0);
        double screenBottom = byId.values().stream().mapToDouble(b -> b.y() + b.h()).max().orElse(base);
        // 화면 맨 위 블록에는 위 여백이 없다 — 그대로 쓰면 아래로 옮겼을 때 앞 줄에 들러붙는다. 그 자리와
        // 나란히 선 블록 사이에는 다른 블록들이 쓰던 간격의 중앙값을 빌려 쓴다(하나도 없으면 최소 간격).
        double[] gaps = byId.values().stream().mapToDouble(Block::gapBefore).filter(g -> g > EPS).sorted().toArray();
        double defaultGap = gaps.length == 0 ? MIN_BLOCK_GAP : gaps[gaps.length / 2];

        Map<String, double[]> shift = new LinkedHashMap<>();
        double cursor = base;
        double widest = 0;
        for (int i = 0; i < rows.size(); i++) {
            List<Block> line = rows.get(i);
            if (i > 0) {
                double gapBefore = line.get(0).gapBefore();
                cursor += gapBefore > EPS ? gapBefore : defaultGap;
            }
            double x = left;
            double tallest = 0;
            for (Block b : line) {
                shift.put(b.id(), new double[]{x - b.x(), cursor - b.y()});
                x += b.w() + defaultGap;
                tallest = Math.max(tallest, b.h());
            }
            widest = Math.max(widest, x - defaultGap - left);
            cursor += tallest;
        }

        List<Sourced> out = new ArrayList<>();
        for (Sourced s : elements) {
            Element e = s.element();
            if (e.blockId() != null) {
                double[] d = shift.get(e.blockId());
                if (d != null) out.add(new Sourced(s.index(), moved(e, d[0], d[1])));
                continue;
            }
            if (e.y() <= base + EPS && e.y() + e.h() >= screenBottom - EPS) {
                // 화면 전체를 감싼 배경 — 가로는 제자리에 두고 새로 쌓은 크기까지만 늘린다(나란히 세운
                // 줄이 화면보다 넓어지면 그만큼 모자란다).
                double width = Math.max(e.w(), left + widest - e.x());
                out.add(new Sourced(s.index(), placed(e, e.x(), base, width, cursor - base)));
            }
        }
        return out;
    }

    private static boolean asCaptured(List<List<Block>> rows, Collection<Block> blocks) {
        List<List<String>> screen = new ArrayList<>();
        Block prev = null;
        for (Block b : blocks) {
            if (prev == null || b.row() != prev.row()) screen.add(new ArrayList<>());
            screen.get(screen.size() - 1).add(b.id());
            prev = b;
        }
        List<List<String>> chosen = rows.stream().map(line -> line.stream().map(Block::id).toList()).toList();
        return screen.equals(chosen);
    }

    private static Element moved(Element e, double dx, double dy) {
        return rebuilt(e, e.x() + dx, e.y() + dy, e.w(), e.h(), dy);
    }

    private static Element placed(Element e, double x, double y, double w, double h) {
        return rebuilt(e, x, y, w, h, y - e.y());
    }

    private static Element rebuilt(Element e, double x, double y, double w, double h, double rowShift) {
        // 표의 행도 문서 좌표를 들고 있다 — 같이 옮기지 않으면 표만 제자리에 남는다.
        List<TableRow> rows = e.rows() == null ? null : e.rows().stream()
                .map(r -> r == null ? null : new TableRow(r.y() + rowShift, r.h(), r.cells()))
                .toList();
        return new Element(e.kind(), x, y, w, h, e.fill(), e.stroke(), e.strokeWidth(),
                e.radius(), e.runs(), e.align(), e.wrap(), rows, e.colWidths(), e.chart(), e.image(), e.blockId(),
                e.gradient());
    }

    /**
     * 화면 전체를 한 장에 놓는 칸들. 칸 수마다 배율을 재어 가장 큰 것을 고르고, 같은 배율이면 적은 쪽을
     * 고른다 — 칸이 늘수록 읽는 순서가 위→아래에서 멀어지므로 이득이 없으면 늘리지 않는다.
     *
     * <p>칸 수를 정한 뒤에는 그 수에 담기는 <b>가장 낮은 칸 높이</b>를 찾아 나눈다. 높이를 화면 높이 ÷
     * 칸 수로 못 박으면 앞 칸이 먼저 차고 끝 칸이 텅 비는데, 배율은 가장 긴 칸이 정하므로 그만큼 작게
     * 담기고 슬라이드 아래가 남는다.
     */
    static List<Page> columns(List<Element> elements, double width) {
        double left = elements.stream().mapToDouble(Element::x).min().orElse(0);
        double right = elements.stream().mapToDouble(e -> e.x() + e.w()).max().orElse(width);
        double top = elements.stream().mapToDouble(Element::y).min().orElse(0);
        double bottom = elements.stream().mapToDouble(e -> e.y() + e.h()).max().orElse(1);
        // 화면 폭이 아니라 내용이 실제로 차지한 폭이다 — 여백까지 담으면 그만큼 더 줄어든다.
        double contentW = Math.max(1, right - left);
        double contentH = Math.max(1, bottom - top);

        // 가로질러 자를 수 없는 가장 긴 조각(배경 상자·표가 아닌 요소, 표의 행). 칸이 이보다 낮으면 그 요소는
        // 제 위 끝이 든 칸에 통째로 그려져 슬라이드 아래로 넘친다.
        double atomic = 0;
        for (Element e : elements) {
            if (isTable(e)) {
                for (TableRow r : e.rows()) atomic = Math.max(atomic, r.h());
            } else if (!"box".equals(e.kind())) {
                atomic = Math.max(atomic, e.h());
            }
        }

        List<double[]> best = null;
        double bestScale = 0;
        for (int k = 1; k <= MAX_COLUMNS; k++) {
            double room = SLIDE_W - 2 * MARGIN - (k - 1) * COLUMN_GAP;
            if (room <= 0) break;
            // 배율은 폭이 정하는 값을 넘지 못하고, 그 값은 칸이 늘수록 작아진다 — 이미 그보다 크게
            // 담고 있으면 더 나눠 볼 것이 없다.
            double widthBound = Math.min(1.0, room / (k * contentW));
            // 비교는 비율로 한다 — 아주 긴 화면은 배율이 0.001 아래라 절대값 여유가 더 나은 칸 수를 버린다.
            if (best != null && widthBound <= bestScale * 1.001) break;
            List<double[]> slices = balanced(elements, contentH, atomic, k);
            if (slices.size() > k) continue;
            double scale = scaleFor(slices, contentW);
            if (best == null || scale > bestScale * 1.001) {
                best = slices;
                bestScale = scale;
            }
        }
        if (best == null) {
            best = paginate(elements, contentH);
            bestScale = scaleFor(best, contentW);
        }
        // 칸 수가 정해졌으면 그 수로 고르게 다시 나눈다 — 배율은 그대로지만 마지막 칸만 반쯤 비는 모양이
        // 사라진다. 고르게 나눴더니 칸이 늘면(경계가 안 맞는 화면) 원래 것을 쓴다.
        List<double[]> even = paginate(elements, best.stream().mapToDouble(s -> s[1] - s[0]).max().orElse(contentH),
                best.size());
        if (even.size() == best.size() && scaleFor(even, contentW) >= bestScale * 0.999) {
            best = even;
            bestScale = scaleFor(best, contentW);
        }

        double tallest = best.stream().mapToDouble(s -> s[1] - s[0]).max().orElse(contentH);
        double used = best.size() * contentW * bestScale + (best.size() - 1) * COLUMN_GAP;
        double startX = (SLIDE_W - used) / 2;
        // 남는 세로 공간은 위아래로 나눠 가진다 — 위쪽에 몰아 두면 짧은 보고서가 슬라이드 위에 붙는다.
        double startY = MARGIN + Math.max(0, (SLIDE_H - 2 * MARGIN - tallest * bestScale) / 2);
        List<Page> pages = new ArrayList<>();
        for (int i = 0; i < best.size(); i++) {
            double[] slice = best.get(i);
            // 첫·끝 칸의 own 은 열어 둔다 — 요소가 내용 구간 밖에서 시작해도 어느 칸엔가는 실린다.
            double ownTop = i == 0 ? -Double.MAX_VALUE : slice[0];
            double ownBottom = i == best.size() - 1 ? Double.MAX_VALUE : best.get(i + 1)[0];
            double offsetX = startX + i * (contentW * bestScale + COLUMN_GAP) - left * bestScale;
            pages.add(new Page(ownTop, ownBottom, slice[0], slice[1], bestScale, offsetX, startY));
        }
        return pages;
    }

    /**
     * {@code k} 칸에 담기는 <b>가장 낮은</b> 칸 높이로 나눈 결과. 칸을 고르게 채워 가장 긴 칸을 낮춘다 —
     * 배율은 그 가장 긴 칸이 정하므로, 낮출수록 크게 담긴다.
     *
     * <p>칸 높이를 낮출수록 칸 수는 늘기만 하므로(줄지 않는다) 반으로 좁혀 가며 찾는다.
     */
    private static List<double[]> balanced(List<Element> elements, double contentH, double atomic, int k) {
        List<double[]> fit = paginate(elements, contentH);
        if (fit.size() > k) return fit;
        double lo = Math.min(atomic, contentH);
        double hi = contentH;
        for (int i = 0; i < 12 && hi - lo > 1; i++) {
            double mid = (lo + hi) / 2;
            List<double[]> slices = paginate(elements, mid);
            if (slices.size() <= k) {
                hi = mid;
                fit = slices;
            } else {
                lo = mid;
            }
        }
        return fit;
    }

    /** 칸들을 한 장에 세웠을 때의 배율. 가로(칸 수)와 세로(가장 긴 칸) 중 더 빡빡한 쪽이 정한다. */
    private static double scaleFor(List<double[]> slices, double contentW) {
        double room = SLIDE_W - 2 * MARGIN - (slices.size() - 1) * COLUMN_GAP;
        if (room <= 0) return 0;
        double tallest = slices.stream().mapToDouble(s -> Math.max(1, s[1] - s[0])).max().orElse(1);
        return Math.min(1.0, Math.min(room / (slices.size() * contentW), (SLIDE_H - 2 * MARGIN) / tallest));
    }

    static List<double[]> paginate(List<Element> elements, double pageHeight) {
        return paginate(elements, pageHeight, 0);
    }

    /**
     * 요소 경계에서 나눈 세로 구간들. 한 칸 높이를 넘지 않는 요소(표는 행)는 가로지르지 않고, 그런 자리가
     * 없을 때만 한 칸 높이에서 자른다.
     *
     * <p>{@code columns} 가 0 보다 크면 그 수로 <b>고르게</b> 나눈다 — 한도 안에서 가장 아래가 아니라
     * 남은 높이를 남은 칸 수로 나눈 자리에 가장 가까운 경계를 고른다. 앞 칸부터 채우면 마지막 칸만
     * 반쯤 비고, 그 빈자리가 슬라이드 아래에 그대로 남는다.
     */
    static List<double[]> paginate(List<Element> elements, double pageHeight, int columns) {
        if (elements.isEmpty()) return List.of(new double[]{0, pageHeight});
        // 한 칸보다 큰 배경 상자는 내용을 감쌀 뿐이라 시작·끝·다음 칸 자리를 정하지 않는다 — 셈에 넣으면
        // 내용이 끝난 뒤에도 배경 조각만 담긴 빈 칸이 이어진다.
        List<Element> content = elements.stream().filter(e -> !isContainer(e, pageHeight)).toList();
        if (content.isEmpty()) content = elements;

        List<double[]> blocks = new ArrayList<>();
        double top = Double.MAX_VALUE;
        double bottom = 0;
        for (Element e : content) {
            top = Math.min(top, e.y());
            bottom = Math.max(bottom, e.y() + e.h());
            if (isTable(e)) {
                for (TableRow r : e.rows()) {
                    if (r.h() <= pageHeight) blocks.add(new double[]{r.y(), r.y() + r.h()});
                }
            } else if (e.h() <= pageHeight) {
                blocks.add(new double[]{e.y(), e.y() + e.h()});
            }
        }

        List<double[]> pages = new ArrayList<>();
        double start = top;
        while (start < bottom - EPS) {
            double limit = start + pageHeight;
            if (limit >= bottom - EPS) {
                // 마지막 칸은 남은 내용까지다 — 빈 아래쪽까지 재면 칸 높이가 부풀어 배율이 작아진다.
                pages.add(new double[]{start, bottom});
                break;
            }
            int left = columns - pages.size();
            double target = left > 1 ? Math.min(limit, start + (bottom - start) / left) : limit;
            double cut = cut(blocks, start, limit, target);
            double next = nextStart(content, cut);
            if (next <= start + EPS || pages.size() >= MAX_ROWS) {
                // 앞으로 못 나간다 — 좌표가 double 정밀도를 넘어 start + pageHeight 가 start 와 같다. 남은
                // 것은 한 칸에 담는다(끝없이 빈 칸을 쌓지 않는다).
                pages.add(new double[]{start, bottom});
                break;
            }
            pages.add(new double[]{start, cut});
            start = next;
        }
        // 내용 높이가 EPS 아래면 while 이 한 번도 안 돈다 — 칸이 없으면 아무것도 안 그려진다.
        if (pages.isEmpty()) pages.add(new double[]{top, bottom});
        return pages;
    }

    /** 자를 자리 — 목표에 가장 가깝고 어떤 요소도 가로지르지 않는 경계. 같은 거리면 아래쪽(많이 담는 쪽). */
    private static double cut(List<double[]> blocks, double start, double limit, double target) {
        List<Double> candidates = new ArrayList<>();
        candidates.add(limit);
        for (double[] b : blocks) {
            for (double edge : b) {
                if (edge > start + EPS && edge < limit) candidates.add(edge);
            }
        }
        candidates.sort(Comparator.<Double>comparingDouble(c -> Math.abs(c - target))
                .thenComparing(Comparator.reverseOrder()));
        for (double c : candidates) {
            boolean crosses = blocks.stream().anyMatch(b -> b[0] + EPS < c && c < b[1] - EPS);
            if (!crosses) return c;
        }
        return limit;
    }

    // 자른 자리 아래의 빈 공간은 건너뛰어 다음 장이 내용으로 시작하게 한다.
    private static double nextStart(List<Element> elements, double cut) {
        double next = Double.MAX_VALUE;
        for (Element e : elements) {
            if (isTable(e)) {
                for (TableRow r : e.rows()) {
                    if (r.y() + r.h() > cut + EPS) next = Math.min(next, Math.max(cut, r.y()));
                }
            } else if (e.y() + e.h() > cut + EPS) {
                next = Math.min(next, Math.max(cut, e.y()));
            }
        }
        return next;
    }

    private static boolean isContainer(Element e, double pageHeight) {
        return "box".equals(e.kind()) && e.h() > pageHeight;
    }

    private static boolean isTable(Element e) {
        return "table".equals(e.kind()) && e.rows() != null && !e.rows().isEmpty();
    }

    /**
     * 이 칸에서 요소가 차지할 자리. 이 칸에 안 실리면 null. {@code clipped} 는 칸 경계에서 잘린 조각이라는
     * 뜻이다(잘린 배경 상자는 둥근 모서리를 잃는다).
     *
     * <p>그리는 쪽과 미리보기가 <b>같은 답</b>을 보는 자리다 — 자리 판정이 두 벌이 되면 미리보기가
     * 파일과 다른 화면을 약속하게 된다.
     */
    static Spot place(Element e, Page page) {
        if (isTable(e)) {
            List<TableRow> rows = e.rows().stream().filter(r -> page.owns(r.y())).toList();
            if (rows.isEmpty()) return null;
            double height = rows.stream().mapToDouble(TableRow::h).sum();
            return new Spot(page.rect(e.x(), rows.get(0).y(), e.w(), height), false);
        }
        if ("box".equals(e.kind())) {
            boolean owned = page.owns(e.y());
            boolean spills = e.y() + e.h() > page.ownBottom() + EPS;
            if (owned && !spills) return new Spot(page.rect(e.x(), e.y(), e.w(), e.h()), false);
            // 이 칸 경계를 넘나드는 배경 상자 — 보이는 부분만 깐다. 다른 칸의 상자는 건드리지 않는다.
            boolean entersFromAbove = e.y() < page.ownTop() - EPS && e.y() + e.h() > page.ownTop() + EPS;
            if (!(owned && spills) && !entersFromAbove) return null;
            double y0 = Math.max(e.y(), page.viewTop());
            double y1 = Math.min(e.y() + e.h(), page.viewBottom());
            if (y1 - y0 <= EPS) return null;
            return new Spot(page.rect(e.x(), y0, e.w(), y1 - y0), true);
        }
        if (!page.owns(e.y())) return null;
        return new Spot(page.rect(e.x(), e.y(), e.w(), e.h()), false);
    }

    record Spot(Rectangle2D rect, boolean clipped) {
    }

    private void draw(XMLSlideShow ppt, XSLFSlide slide, Element e, Page page) {
        Spot spot = place(e, page);
        if (spot == null) return;
        Rectangle2D rect = spot.rect();
        if (isTable(e)) {
            drawTable(slide, e, page, rect);
            return;
        }
        switch (e.kind()) {
            case "box" -> drawBox(slide, e, rect,
                    spot.clipped() || e.radius() == null ? 0 : e.radius() * page.scale(), page.scale());
            case "text" -> drawText(slide, e, rect, page.scale());
            case "image" -> drawImage(ppt, slide, e.image(), rect);
            case "chart" -> drawChart(ppt, slide, e, rect, page.scale());
            default -> {
            }
        }
    }

    private static void drawBox(XSLFSlide slide, Element e, Rectangle2D rect, double radius, double scale) {
        Color fill = color(e.fill());
        Color stroke = color(e.stroke());
        if (fill == null && stroke == null) return;
        XSLFAutoShape shape = slide.createAutoShape();
        shape.setShapeType(radius > EPS ? ShapeType.ROUND_RECT : ShapeType.RECT);
        shape.setAnchor(rect);
        if (!gradientFill(shape, e.gradient()) && fill != null) shape.setFillColor(fill);
        if (stroke != null) {
            shape.setLineColor(stroke);
            shape.setLineWidth(Math.max(0.25, (e.strokeWidth() == null ? 1 : e.strokeWidth()) * scale));
        }
        if (radius > EPS) {
            // 둥근 모서리 반경은 짧은 변 대비 비율(1/100000)로 적는다. 절반이 원의 한계다.
            double shortSide = Math.min(rect.getWidth(), rect.getHeight());
            long adj = Math.min(50000, Math.round(radius / shortSide * 100000));
            CTPresetGeometry2D geometry = ((CTShape) shape.getXmlObject()).getSpPr().getPrstGeom();
            CTGeomGuide gd = (geometry.isSetAvLst() ? geometry.getAvLst() : geometry.addNewAvLst()).addNewGd();
            gd.setName("adj");
            gd.setFmla("val " + adj);
        }
    }

    // 못 읽는 색이 하나라도 있으면 그리지 않는다 — 지점 하나가 빠진 그라데이션은 화면과 다른 색이 된다.
    private static boolean gradientFill(XSLFAutoShape shape, Gradient gradient) {
        if (gradient == null || gradient.stops() == null || gradient.stops().size() < 2) return false;
        List<Color> colors = new ArrayList<>();
        for (GradientStop stop : gradient.stops()) {
            Color c = stop == null ? null : stopColor(stop.color());
            if (c == null) return false;
            colors.add(c);
        }
        CTShapeProperties spPr = ((CTShape) shape.getXmlObject()).getSpPr();
        if (spPr.isSetSolidFill()) spPr.unsetSolidFill();
        if (spPr.isSetNoFill()) spPr.unsetNoFill();
        CTGradientFillProperties grad = spPr.addNewGradFill();
        grad.setRotWithShape(true);
        CTGradientStopList list = grad.addNewGsLst();
        for (int i = 0; i < colors.size(); i++) {
            double position = Math.max(0, Math.min(1, gradient.stops().get(i).position()));
            CTGradientStop gs = list.addNewGs();
            gs.setPos(Math.round(position * 100_000));
            Color c = colors.get(i);
            CTSRgbColor rgb = gs.addNewSrgbClr();
            rgb.setVal(new byte[]{(byte) c.getRed(), (byte) c.getGreen(), (byte) c.getBlue()});
            if (c.getAlpha() < 255) rgb.addNewAlpha().setVal(Math.round(c.getAlpha() / 255f * 100_000));
        }
        // CSS 는 0° 가 위쪽, PPT 는 0° 가 오른쪽이다(둘 다 시계 방향). 상자 비율로 각을 늘이지 않는다(scaled=false)
        // — CSS 의 각도 선도 상자 모양을 따라 휘지 않는다.
        double ooxml = ((gradient.angle() - 90) % 360 + 360) % 360;
        grad.addNewLin().setAng((int) Math.round(ooxml * 60_000));
        grad.getLin().setScaled(false);
        return true;
    }

    // color() 는 다 비친 색을 "칠하지 않음"(null)으로 읽지만, 그라데이션에서 다 비친 지점은 사라지는 끝이라 남긴다.
    private static Color stopColor(String css) {
        Color c = color(css);
        if (c != null || css == null || css.trim().length() != 9) return c;
        Color opaque = color(css.trim().substring(0, 7));
        return opaque == null ? null : new Color(opaque.getRed(), opaque.getGreen(), opaque.getBlue(), 0);
    }

    private static void drawText(XSLFSlide slide, Element e, Rectangle2D rect, double scale) {
        if (e.runs() == null || e.runs().isEmpty()) return;
        TextAlign align = align(e.align());
        boolean wrap = Boolean.TRUE.equals(e.wrap());
        XSLFTextBox box = slide.createTextBox();
        // 한 줄짜리는 줄바꿈을 끄고 여유 폭까지 준다. 넓히는 쪽은 글이 붙박인 변의 반대쪽이다 —
        // 가운데 정렬은 양쪽으로 반씩 늘려야 가운데가 그대로다.
        box.setAnchor(wrap ? rect : widen(rect, rect.getWidth() * NO_WRAP_SLACK, align));
        box.setInsets(new Insets2D(0, 0, 0, 0));
        box.setWordWrap(wrap);
        box.setTextAutofit(TextAutofit.NONE);
        box.setVerticalAlignment(VerticalAlignment.TOP);
        Color fill = color(e.fill());
        if (fill != null) box.setFillColor(fill);
        box.clearText();

        XSLFTextParagraph paragraph = paragraph(box.addNewTextParagraph(), align);
        for (TextRun run : e.runs()) {
            if (run == null || run.text() == null) continue;
            String[] lines = run.text().split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) paragraph = paragraph(box.addNewTextParagraph(), align);
                if (lines[i].isEmpty()) continue;
                XSLFTextRun r = paragraph.addNewTextRun();
                r.setText(lines[i]);
                style(r, run.font(), run.fontSize(), run.bold(), run.italic(), run.underline(), run.color(), scale);
            }
        }
    }

    private static void drawTable(XSLFSlide slide, Element e, Page page, Rectangle2D rect) {
        List<TableRow> rows = e.rows().stream().filter(r -> page.owns(r.y())).toList();
        if (rows.isEmpty()) return;
        int cols = e.colWidths() != null && !e.colWidths().isEmpty()
                ? e.colWidths().size()
                : rows.stream().mapToInt(r -> r.cells() == null ? 0 : r.cells().stream()
                        .mapToInt(c -> c == null || c.colspan() == null ? 1 : Math.max(1, c.colspan())).sum())
                .max().orElse(0);
        if (cols == 0) return;

        XSLFTable table = slide.createTable(rows.size(), cols);
        table.setAnchor(rect);
        for (int c = 0; c < cols; c++) {
            double w = e.colWidths() != null && c < e.colWidths().size() && e.colWidths().get(c) != null
                    ? e.colWidths().get(c) : e.w() / cols;
            table.setColumnWidth(c, w * page.scale());
        }
        for (int r = 0; r < rows.size(); r++) {
            TableRow row = rows.get(r);
            table.setRowHeight(r, row.h() * page.scale());
            if (row.cells() == null) continue;
            int col = 0;
            for (TableCell spec : row.cells()) {
                if (col >= cols) break;
                if (spec == null) {
                    col++;
                    continue;
                }
                int span = Math.min(cols - col, spec.colspan() == null ? 1 : Math.max(1, spec.colspan()));
                if (span > 1) table.mergeCells(r, r, col, col + span - 1);
                XSLFTableCell cell = table.getCell(r, col);
                cell.setLeftInset(3);
                cell.setRightInset(3);
                cell.setTopInset(1);
                cell.setBottomInset(1);
                cell.setVerticalAlignment(VerticalAlignment.MIDDLE);
                Color fill = color(spec.fill());
                if (fill != null) cell.setFillColor(fill);
                Color border = color(spec.borderColor());
                if (border != null) {
                    cell.setBorderColor(BorderEdge.bottom, border);
                    cell.setBorderWidth(BorderEdge.bottom, 0.75);
                }
                XSLFTextRun run = cell.setText(spec.text() == null ? "" : spec.text());
                paragraph(run.getParagraph(), align(spec.align()));
                style(run, spec.font(), spec.fontSize(), spec.bold(), null, null, spec.color(), page.scale());
                col += span;
            }
        }
    }

    private static void drawImage(XMLSlideShow ppt, XSLFSlide slide, String dataUrl, Rectangle2D rect) {
        if (dataUrl == null) return;
        int comma = dataUrl.indexOf(',');
        if (!dataUrl.startsWith("data:") || comma < 0 || !dataUrl.substring(0, comma).endsWith(";base64")) return;
        String mime = dataUrl.substring(5, dataUrl.indexOf(';'));
        PictureType type = switch (mime) {
            case "image/png" -> PictureType.PNG;
            case "image/jpeg", "image/jpg" -> PictureType.JPEG;
            default -> null;
        };
        if (type == null) return;
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(dataUrl.substring(comma + 1));
        } catch (IllegalArgumentException ex) {
            log.warn("PPT 내보내기: 이미지 디코딩 실패 — 건너뜀 ({})", ex.getMessage());
            return;
        }
        XSLFPictureData data = ppt.addPicture(bytes, type);
        slide.createPicture(data).setAnchor(rect);
    }

    private static void drawChart(XMLSlideShow ppt, XSLFSlide slide, Element e, Rectangle2D rect, double scale) {
        if (ReportPptxChart.supports(e.chart())) {
            int shapesBefore = slide.getShapes().size();
            try {
                ReportPptxChart.draw(ppt, slide, e.chart(), rect, scale);
                return;
            } catch (RuntimeException ex) {
                // 차트 한 장 때문에 파일 전체를 잃지 않는다. 그리다 만 틀은 걷어낸다 — 남기면 빈 차트 자리가
                // 그림을 가린다. 대신 브라우저가 함께 실어 보낸 그림을 넣는다.
                log.warn("PPT 내보내기: 차트 변환 실패(type={}) — 이미지로 대체", e.chart().type(), ex);
                List<XSLFShape> shapes = slide.getShapes();
                for (int i = shapes.size() - 1; i >= shapesBefore; i--) {
                    slide.removeShape(shapes.get(i));
                }
            }
        }
        drawImage(ppt, slide, e.image(), rect);
    }

    private static Rectangle2D widen(Rectangle2D rect, double slack, TextAlign align) {
        double x = switch (align) {
            case RIGHT -> rect.getX() - slack;
            case CENTER -> rect.getX() - slack / 2;
            default -> rect.getX();
        };
        return new Rectangle2D.Double(x, rect.getY(), rect.getWidth() + slack, rect.getHeight());
    }

    private static XSLFTextParagraph paragraph(XSLFTextParagraph p, TextAlign align) {
        p.setTextAlign(align);
        p.setSpaceBefore(0d);
        p.setSpaceAfter(0d);
        return p;
    }

    private static void style(XSLFTextRun r, String font, Double fontSize, Boolean bold, Boolean italic,
                              Boolean underline, String css, double scale) {
        // 글자는 배율을 그대로 따른다 — 하한을 두면 줄인 상자 밖으로 글이 넘쳐 서로 겹친다(1pt 는 PPT 하한).
        r.setFontSize(Math.max(1, (fontSize == null ? 14 : fontSize) * scale));
        String family = font == null || font.isBlank() ? FONT : font.strip();
        r.setFontFamily(family);
        r.setFontFamily(family, FontGroup.EAST_ASIAN);
        r.setBold(Boolean.TRUE.equals(bold));
        r.setItalic(Boolean.TRUE.equals(italic));
        r.setUnderlined(Boolean.TRUE.equals(underline));
        Color c = color(css);
        if (c != null) r.setFontColor(c);
    }

    private static TextAlign align(String align) {
        if (align == null) return TextAlign.LEFT;
        return switch (align) {
            case "center" -> TextAlign.CENTER;
            case "right", "end" -> TextAlign.RIGHT;
            case "justify" -> TextAlign.JUSTIFY;
            default -> TextAlign.LEFT;
        };
    }

    /** {@code #RGB}·{@code #RRGGBB}·{@code #RRGGBBAA}. 읽을 수 없거나 완전히 투명하면 null. */
    static Color color(String css) {
        if (css == null) return null;
        String hex = css.trim();
        if (!hex.startsWith("#")) return null;
        hex = hex.substring(1);
        if (hex.length() == 3) {
            hex = "" + hex.charAt(0) + hex.charAt(0) + hex.charAt(1) + hex.charAt(1) + hex.charAt(2) + hex.charAt(2);
        }
        if (hex.length() != 6 && hex.length() != 8) return null;
        try {
            int r = Integer.parseInt(hex.substring(0, 2), 16);
            int g = Integer.parseInt(hex.substring(2, 4), 16);
            int b = Integer.parseInt(hex.substring(4, 6), 16);
            int a = hex.length() == 8 ? Integer.parseInt(hex.substring(6, 8), 16) : 255;
            return a == 0 ? null : new Color(r, g, b, a);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String filename(String title) {
        String base = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
        return (base.isEmpty() ? "보고서" : base) + ".pptx";
    }
}
