package com.daquv.quvi.service.notification;

import com.daquv.quvi.service.download.DownloadLinkSigner;
import org.springframework.web.util.HtmlUtils;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 알림의 표를 메일 HTML 로 — 값은 전부 escape 한다. 메일 앱은 JS 를 돌리지 않고 일부는 style 블록을 버려, 모양은 태그에 직접 단다.
 */
final class NotificationMailHtml {

    // 메일 서식의 기본 — Universe 가 칸에 적은 선언은 이 뒤에 붙어 같은 속성을 덮는다. 기본을 갈아치우지 않는 까닭: margin 처럼
    // 허용 목록 밖이라 운영자가 다시 적을 수 없는 선언이 기본에 있다.
    private static final String TABLE = "border-collapse:collapse;font-size:13px;margin:0 0 16px";
    // 값 안의 줄바꿈은 칸 안의 줄바꿈으로 보인다 — 값은 escape 되므로 SQL 이 줄을 나누는 길은 이것뿐이다. 메일 서식이 칸에
    // white-space 를 적으면 그 선언이 뒤에 와 이것을 덮는다(줄바꿈 처리는 모양이라 Universe 가 고른다).
    private static final String CELL = "border:1px solid #d0d7de;padding:4px 8px;white-space:pre-line";
    private static final String HEADER = "background:#f6f8fa;text-align:left";
    private static final String TEXT = "margin:0 0 16px;white-space:pre-wrap";
    private static final String TITLE = "font-weight:bold;margin:0 0 6px";
    // chat 화면의 배포 색과 같다(APP_THEME_PRIMARY_COLOR). 카드 바탕·테두리는 이 색을 흰색에 옅게 섞어 버튼만 진하게 선다.
    private static final String DEFAULT_ACCENT = "#1785ff";
    private static final String DEFAULT_BRAND = "QUVI";
    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");

    private NotificationMailHtml() {
    }

    static String render(String text, List<NotificationMessage.Table> tables) {
        return render(text, tables, null, null, null, null, null, NotificationFrameText.KO);
    }

    static NotificationMailStyle defaults() {
        return new NotificationMailStyle(TABLE, HEADER, CELL, TEXT, TITLE);
    }

    /**
     * @param response  받은 사람이 그 알림에 응답하는 자리(기록·신고). null 이면 싣지 않는다
     * @param downloads 로그인해 받는 파일 링크. null 이면 싣지 않는다
     * @param accent    응답 버튼 색. {@code #RRGGBB} 가 아니면 기본색
     * @param brandName 링크 안내 글에 쓰는 서비스 이름. 비면 {@code QUVI}
     * @param style     그 Universe 의 메일 서식. null 이면 기본 서식
     * @param frame     버튼·안내 문구의 언어
     */
    static String render(String text, List<NotificationMessage.Table> tables, NotificationContent.Response response,
                         NotificationContent.Downloads downloads, String accent, String brandName,
                         NotificationMailStyle style, NotificationFrameText frame) {
        NotificationMailStyle custom = style == null ? new NotificationMailStyle() : style;
        // style 값은 허용 목록을 지나 따옴표·꺾쇠가 들 수 없지만, 속성 값으로 들어가므로 escape 한다.
        String tableStyle = esc(styled(TABLE, custom.getTable()));
        String cellStyle = styled(CELL, custom.getCell());
        // 열 이름 칸은 칸 서식 위에 얹힌다 — 칸의 테두리·여백을 바꾸면 열 이름 칸도 같이 바뀌어야 표가 어긋나지 않는다.
        String headerStyle = esc(styled(cellStyle + ";" + HEADER, custom.getHeader()));
        String dataStyle = esc(cellStyle);
        StringBuilder sb = new StringBuilder("<div style=\"font-family:sans-serif;color:#1f2328\">");
        if (text != null && !text.isBlank()) {
            // 글은 줄바꿈과 허용한 서식만 살리고 나머지는 글자로 싣는다. 서식에 목록·인용 같은 블록이 들 수 있어 p 가 아니라 div 다.
            sb.append("<div style=\"").append(esc(styled(TEXT, custom.getText()))).append("\">")
                    .append(NotificationMailText.html(text)).append("</div>");
        }
        if (response != null) {
            sb.append(respondCard(response, accent, frame));
        }
        for (NotificationMessage.Table t : tables) {
            if (t.title() != null && !t.title().isBlank()) {
                sb.append("<p style=\"").append(esc(styled(TITLE, custom.getTitle()))).append("\">").append(esc(t.title()))
                        .append("</p>");
            }
            sb.append("<table style=\"").append(tableStyle).append("\"><tr>");
            for (String column : t.columns()) {
                sb.append("<th style=\"").append(headerStyle).append("\">").append(esc(column)).append("</th>");
            }
            sb.append("</tr>");
            for (Object[] row : t.rows()) {
                sb.append("<tr>");
                for (int i = 0; i < row.length; i++) {
                    boolean numeric = i < t.numeric().size() && Boolean.TRUE.equals(t.numeric().get(i));
                    // 숫자 열의 오른쪽 정렬은 칸 서식보다 뒤에 와 늘 선다 — 자릿수가 세로로 맞아야 읽힌다.
                    sb.append("<td style=\"").append(dataStyle).append(numeric ? ";text-align:right" : "").append("\">")
                            .append(row[i] == null ? "" : esc(row[i].toString())).append("</td>");
                }
                sb.append("</tr>");
            }
            sb.append("</table>");
            if (t.truncated()) {
                sb.append("<p style=\"color:#656d76;font-size:12px;margin:-8px 0 16px\">")
                        .append(esc(frame.truncatedNote(t.rows().size()))).append("</p>");
            }
        }
        if (downloads != null && !downloads.isEmpty()) {
            // 파일을 붙이지 않고 링크를 단다 — 붙인 파일은 로그인도 기한도 없는 사본이 된다. 링크는 로그인한 그 Universe 사람에게만 열린다.
            sb.append("<p style=\"margin:0 0 6px\">");
            if (downloads.rowsXlsx() != null) {
                sb.append(frame.rowsDownloadLabel()).append("<a href=\"").append(esc(downloads.rowsXlsx())).append("\">Excel</a> · ")
                        .append("<a href=\"").append(esc(downloads.rowsCsv())).append("\">CSV</a>");
            }
            if (downloads.fileUrl() != null) {
                if (downloads.rowsXlsx() != null) {
                    sb.append("<br>");
                }
                sb.append(frame.fileLabel()).append("<a href=\"").append(esc(downloads.fileUrl())).append("\">")
                        .append(esc(downloads.fileName())).append("</a>");
            }
            String brand = esc(brandName == null || brandName.isBlank() ? DEFAULT_BRAND : brandName.strip());
            sb.append("</p><p style=\"color:#656d76;font-size:12px;margin:0 0 16px\">")
                    .append(frame.downloadLoginNote(brand, DownloadLinkSigner.TTL)).append("</p>");
        }
        if (downloads != null && downloads.hasReport()) {
            // 서명한 링크가 아니라서 위의 "기한 뒤 닫힌다" 문장을 같이 쓰지 못한다 — 따로 단다.
            String brand = esc(brandName == null || brandName.isBlank() ? DEFAULT_BRAND : brandName.strip());
            sb.append("<p style=\"margin:0 0 6px\">").append(frame.reportLabel()).append("<a href=\"")
                    .append(esc(downloads.reportUrl())).append("\">").append(esc(downloads.reportTitle())).append("</a></p>")
                    .append("<p style=\"color:#656d76;font-size:12px;margin:0 0 16px\">")
                    .append(frame.reportLoginNote(brand)).append("</p>");
        }
        return sb.append("</div>").toString();
    }

    // 글 바로 아래, 표 위에 한 번 — 표가 길어도 열자마자 보인다. 버튼만 두면 무엇을 남기는지 몰라 글을 함께 싣는다.
    // 글에 업무 용어를 쓰지 않는다: 알림은 어느 업무 데이터로도 나간다.
    // 링크는 화면만 연다 — 메일 보안 검사기가 미리 열어도 아무것도 남지 않는다(신고는 그 화면의 버튼이 한다).
    // 모양은 표 칸의 배경으로 그린다: Outlook 은 a 태그의 padding·배경을 버려 링크 글자만 남긴다.
    private static String respondCard(NotificationContent.Response response, String accent, NotificationFrameText frame) {
        // 배포가 준 값이 style 속성에 그대로 들어간다 — 색 모양이 아니면 쓰지 않는다.
        String button = accent != null && HEX.matcher(accent.strip()).matches() ? accent.strip() : DEFAULT_ACCENT;
        String card = mixWithWhite(button, 0.06);
        String cardBorder = mixWithWhite(button, 0.22);
        String text = frame.respondTextReportOnly();
        // 넓은 메일 창에서 오른쪽 끝 버튼은 눈이 닿지 않는다 — 폭을 내용만큼만 잡고 버튼을 표와 같은 왼쪽 줄에 세운다.
        return "<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:0 0 12px;"
                + "background:" + card + ";border:1px solid " + cardBorder + ";border-radius:8px\"><tr>"
                + "<td style=\"padding:12px 0 12px 14px;white-space:nowrap\">"
                + "<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\"><tr>"
                + "<td bgcolor=\"" + button + "\" style=\"background:" + button + ";border-radius:20px\">"
                + "<a href=\"" + esc(response.url()) + "\" style=\"display:inline-block;padding:9px 20px;font-size:14px;"
                + "font-weight:bold;color:#ffffff;text-decoration:none\">" + frame.respondButton() + "</a></td></tr></table></td>"
                + "<td style=\"padding:12px 18px 12px 14px;font-size:13px;color:#1f2328;white-space:pre-wrap\">" + text + "</td></tr></table>";
    }

    private static String mixWithWhite(String hex, double share) {
        StringBuilder out = new StringBuilder("#");
        for (int i = 1; i < 7; i += 2) {
            int c = Integer.parseInt(hex.substring(i, i + 2), 16);
            out.append(String.format("%02x", Math.round(255 - (255 - c) * share)));
        }
        return out.toString();
    }

    /**
     * 기본 서식 뒤에 Universe 가 적은 선언을 붙인다(escape 전). 적은 값은 저장할 때 허용 목록을 지났어도 여기서 다시 지난다 —
     * 저장된 칸이 고쳐졌거나 허용 목록이 좁아졌으면 그 칸은 기본 서식만 싣는다.
     */
    private static String styled(String base, String custom) {
        String cleaned = custom == null || custom.isBlank() ? null : NotificationMailText.cleanStyle(custom);
        if (cleaned == null || cleaned.isEmpty()) {
            return base;
        }
        return base + ";" + cleaned.substring(0, cleaned.length() - 1);
    }

    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s);
    }
}
