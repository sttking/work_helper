package com.daquv.quviagent.workspace.fileextract;

import java.io.ByteArrayInputStream;
import java.io.IOException;

import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

/**
 * docx → 텍스트 (POI XWPF).
 *
 * <p><b>긁는 범위</b>: 머리말 · 본문 문단 · 표 · 꼬리말 · 텍스트 박스({@code w:txbxContent}).
 * 테스트가 다섯 자리를 다 잠근다 — 한 자리가 빠지면 그 문서는 예외 없이 <b>내용이 모자란 채로</b>
 * 등록되고, 그 고장은 아무 신호도 내지 않는다.
 */
public final class DocxTextExtractor {

    private DocxTextExtractor() {
    }

    /** @param limit 상한에 걸려 읽기를 멈췄으면 그 사유, 아니면 null. null 이 아니면 {@code text} 는 앞부분뿐이다 */
    public record DocxText(String text, String limit) {}

    public static DocxText extract(byte[] content) throws IOException {
        return extract(content, OoxmlLimits.DEFAULT);
    }

    static DocxText extract(byte[] content, OoxmlLimits limits) throws IOException {
        ZipBombGuard.apply();
        String over = limits.inflateLimit("docx", content);
        if (over != null) {
            return new DocxText("", over);
        }
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(content));
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            String text = extractor.getText();
            if (text.length() > limits.chars()) {
                return new DocxText(text.substring(0, limits.chars()), limits.charLimit("docx", null));
            }
            return new DocxText(text, null);
        }
    }
}
