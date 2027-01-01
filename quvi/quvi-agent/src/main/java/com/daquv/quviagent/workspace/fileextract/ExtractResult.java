package com.daquv.quviagent.workspace.fileextract;

/**
 * @param text   추출 텍스트. {@code extracted=false} 면 신뢰할 수 없다 — 호출자는 이걸 본문으로
 *               쓰지 말고 {@code reason} 을 사용자에게 전달한다
 * @param chars  앞뒤 공백만 잘라낸 뒤의 길이 (내부 공백·개행 포함)
 * @param pages  pdf 페이지 수, pptx 슬라이드 수. docx 는 null (docx 에 페이지 개념이 없다)
 * @param reason {@code extracted=false} 일 때만 non-null
 * @param noText 끝까지 읽었는데 글이 거의 없다. 상한에 걸리거나 열지 못한 {@code extracted=false} 는 false 다
 */
public record ExtractResult(String format, String text, int chars, Integer pages,
                            boolean extracted, String reason, boolean noText) {

    public static ExtractResult ok(String format, String text, Integer pages) {
        return new ExtractResult(format, text, text.length(), pages, true, null, false);
    }

    public static ExtractResult weak(String format, String text, Integer pages, String reason) {
        return new ExtractResult(format, text, text.length(), pages, false, reason, false);
    }

    public static ExtractResult noText(String format, String text, Integer pages, String reason) {
        return new ExtractResult(format, text, text.length(), pages, false, reason, true);
    }
}
