package com.daquv.quviagent.mcp;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 데이터 서버(quvi-data)가 비밀이 걸린 확인을 여는 링크({@code <그 배포의 주소>/quvi-bot/secret-card?card=…}). quring 도 같은 페이지를
 * 그리므로 링크의 주소는 버리고 표만 쓴다 — 데이터 서버 앞에 화면이 없는 배포에서도 열리고, 서버가 댄 주소로 사람을 보내지 않는다.
 */
public final class SecretCardLink {

    /** 데이터 서버의 문 — 이 이름으로 끝나는 주소만 비밀 카드를 낸다. */
    public static final String DATA_DOOR = "/mcp/data";
    /** quring 이 그 카드를 그리는 페이지. */
    public static final String PAGE = "/quvi-bot/secret-card";

    // 표는 서명한 base64url 글자뿐이다 — 이 밖의 글자가 있으면 그 링크를 쓰지 않는다.
    private static final Pattern LINK = Pattern.compile("[^?#]*" + PAGE + "\\?card=([A-Za-z0-9._~=-]{1,8192})");

    /**
     * 링크가 든 카드.
     *
     * @param token  서버가 서명한 표
     * @param server 그 카드를 낸 서버의 등록된 이름 — 서명한 서버만 카드를 읽는다. 모르면 null
     */
    public record Card(String token, String server) {
    }

    private SecretCardLink() {
    }

    public static boolean isDataDoor(URI server) {
        String path = server == null ? null : server.getPath();
        if (path == null) {
            return false;
        }
        return (path.endsWith("/") ? path.substring(0, path.length() - 1) : path).endsWith(DATA_DOOR);
    }

    /** 링크가 든 카드의 표. 비밀 카드의 링크가 아니면 null. */
    static String cardOf(String url) {
        Matcher m = LINK.matcher(url == null ? "" : url);
        return m.matches() ? m.group(1) : null;
    }

    /** 그 카드를 여는 quring 의 주소(경로와 query). */
    public static String pageOf(Card card) {
        return PAGE + "?card=" + card.token() + (card.server() == null ? ""
                : "&server=" + URLEncoder.encode(card.server(), StandardCharsets.UTF_8));
    }
}
