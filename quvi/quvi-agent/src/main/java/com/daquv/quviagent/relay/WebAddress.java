package com.daquv.quviagent.relay;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.words.Words;

/**
 * 웹 주소를 견주고 카드에 적는 법.
 *
 * <p>함정: 카드의 사이트 줄은 그 대화가 승인한 사이트의 기록이기도 하다 — 문장({@code card.web.site})을 고치면 저장된 승인을 알아보지 못한다.
 */
public final class WebAddress {

    // scheme 없이 적은 주소도 사람이 적은 주소다. 메일 주소의 뒷부분은 아니다.
    private static final Pattern WRITTEN = Pattern.compile(
            "(?i)https?://[^\\s<>\"'`\\\\]+|(?<![\\w@/.%-])(?:[a-z0-9-]+\\.)+[a-z]{2,}(?::\\d+)?(?:/[^\\s<>\"'`\\\\]*)?");
    private static final Pattern HANGUL = Pattern.compile("[\\p{IsHangul}]");
    private static final Pattern TAIL = Pattern.compile("[.,;:!?)\\]}*_~]+$");

    private WebAddress() {
    }

    /** 글에 적힌 주소들의 {@link #key} — 붙여 쓴 조사와 문장 부호를 뗀 꼴도 함께 낸다. */
    public static Set<String> writtenIn(String text) {
        Set<String> keys = new LinkedHashSet<>();
        Matcher m = WRITTEN.matcher(text == null ? "" : text);
        while (m.find()) {
            String whole = m.group();
            Matcher hangul = HANGUL.matcher(whole);
            for (String form : List.of(whole, hangul.find() ? whole.substring(0, hangul.start()) : whole)) {
                keys.add(key(form));
                keys.add(key(TAIL.matcher(form).replaceFirst("")));
            }
        }
        return keys;
    }

    /** 같은 곳을 여는 주소는 같은 글 — scheme·호스트의 대소문자·조각(#)·끝의 / 는 가리지 않는다. */
    public static String key(String url) {
        String rest = url.strip().replaceFirst("(?i)^https?://", "").replaceFirst("#.*$", "");
        int path = rest.indexOf('/');
        int query = rest.indexOf('?');
        int end = path < 0 ? query : query < 0 ? path : Math.min(path, query);
        String host = end < 0 ? rest : rest.substring(0, end);
        return (host.toLowerCase(Locale.ROOT) + (end < 0 ? "" : rest.substring(end))).replaceFirst("/$", "");
    }

    /** @return 그 주소의 호스트. 읽을 수 없는 주소면 null */
    public static String site(String url) {
        try {
            String host = new URI(url.strip()).getHost();
            return host == null ? null : host.toLowerCase(Locale.ROOT);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** 그 사이트를 승인받은 카드에 있을 줄 — 카드는 지을 때의 언어로 남아 언어마다 하나다. */
    public static List<String> siteLines(String site) {
        return Words.every("card.web.site").stream().map(s -> s.replace("{site}", site)).toList();
    }

    /** 열어도 되는지 묻는 카드 — 주소는 인자 줄에 전부 선다. 주소가 곧 밖으로 나가는 글이다. */
    static ConfirmCard asked(String url) {
        String site = site(url);
        List<String> summary = new ArrayList<>(List.of(Words.say("card.web.open"), Words.say("card.web.why")));
        if (site != null) {
            summary.add(Words.say("card.web.site", "site", site));
            summary.add(Words.say("card.web.restOpens"));
        }
        return ConfirmCard.call(summary, Map.of("url", url));
    }
}
