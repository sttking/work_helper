package com.daquv.quviagent.workspace.fileextract;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;

import org.apache.poi.sl.extractor.SlideShowExtractor;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextParagraph;

/**
 * pptx → 텍스트 (POI XSLF). 슬라이드마다 {@code [Slide n]} 머리 뒤에 제목·본문·표·그룹 안의 글, 그리고 발표자 노트.
 * 슬라이드 경계를 남기는 이유: "3번 슬라이드" 로 묻고 답하는 일이 흔하다. 그림 속 글자는 없다(텍스트 층만).
 */
public final class PptxTextExtractor {

    private PptxTextExtractor() {
    }

    /** @param limit 상한에 걸려 읽기를 멈췄으면 그 사유, 아니면 null. null 이 아니면 {@code text} 는 앞부분뿐이다 */
    public record PptxText(String text, int slides, String limit) {}

    public static PptxText extract(byte[] content) throws IOException {
        return extract(content, OoxmlLimits.DEFAULT);
    }

    static PptxText extract(byte[] content, OoxmlLimits limits) throws IOException {
        ZipBombGuard.apply();
        String over = limits.inflateLimit("pptx", content);
        if (over != null) {
            return new PptxText("", 0, over);
        }
        try (XMLSlideShow show = new XMLSlideShow(new ByteArrayInputStream(content));
             SlideShowExtractor<XSLFShape, XSLFTextParagraph> extractor = new SlideShowExtractor<>(show)) {
            extractor.setSlidesByDefault(true);
            extractor.setNotesByDefault(true);
            extractor.setMasterByDefault(false);
            extractor.setCommentsByDefault(false);
            List<XSLFSlide> slides = show.getSlides();
            StringBuilder sb = new StringBuilder();
            boolean any = false;
            for (int i = 0; i < slides.size(); i++) {
                String slideText = extractor.getText(slides.get(i)).strip();
                if (sb.length() + slideText.length() > limits.chars()) {
                    return new PptxText(sb.toString(), slides.size(),
                            limits.charLimit("pptx", "stopped at slide " + (i + 1) + " of " + slides.size()));
                }
                any |= !slideText.isEmpty();
                if (i > 0) sb.append('\n');
                sb.append("[Slide ").append(i + 1).append("]\n").append(slideText).append('\n');
            }
            // 글이 하나도 없으면 머리만 남은 글을 내지 않는다 — 그림만 있는 덱을 "빈 추출" 로 판정받게.
            return new PptxText(any ? sb.toString() : "", slides.size(), null);
        }
    }
}
