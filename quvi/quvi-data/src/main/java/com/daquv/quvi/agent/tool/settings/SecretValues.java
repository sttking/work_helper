package com.daquv.quvi.agent.tool.settings;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 어느 값이 비밀인가 — agent 가 아니라 도구가 정한다. 칸의 선언이 바닥이고, 선언이 비밀이라 하지 않은 칸도 값이 비밀처럼 생겼으면
 * 평문으로 받지 않는다. 비밀 칸의 값은 사람이 카드의 입력창에서만 넣는다.
 *
 * <p>함정: 모양 판정을 선언의 대신으로 쓰지 않는다 — 놓치는 모양은 늘 있다. 선언에 빠진 칸이 모양까지 피하면 평문으로 대화에 남는다.
 */
public final class SecretValues {

    /** 한 값의 상한 — 정책이 아니라 입력창과 메모리의 한도다. */
    public static final int MAX_LENGTH = 8192;

    private static final Pattern HEX = Pattern.compile("[0-9a-fA-F]{32,}");
    // 쓰는 줄 base64·base64url 의 긴 덩어리 — '-'·'.' 이 든 모델 이름이나 주소는 여기 걸리지 않는다.
    private static final Pattern BASE64ISH = Pattern.compile("[A-Za-z0-9+/_=]{32,}");
    // `/` 로 이은 이름들(API 의 경로 `/1613000/BldRgstHubService/getBrTitleInfo_V2`) — 숫자가 낱말의 끝에만 온다. 무작위
    // base64 에는 숫자가 글자 사이에 섞인다: 32~44자 무작위 값이 이 모양인 비율을 재니 0.07% 아래였다.
    private static final Pattern NAME_PATH = Pattern.compile(
            "/?[A-Za-z]*[0-9]*(?:_[A-Za-z]*[0-9]*)*(?:/[A-Za-z]*[0-9]*(?:_[A-Za-z]*[0-9]*)*)+");
    // JSON 머리(`{"`·`{ `·`{` 줄바꿈)의 base64url 로 시작할 때만 — 긴 낱말 셋을 점으로 이은 응답 필드의 경로도 모양은 같다.
    private static final Pattern JWT = Pattern.compile("(?:eyJ|eyA|ewo)[A-Za-z0-9_-]{7,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}");
    private static final Pattern URL_WITH_PASSWORD = Pattern.compile("[a-zA-Z][a-zA-Z0-9+.-]*://[^/@\\s:]+:[^/@\\s]+@.*");
    private static final Pattern PASSWORD_PAIR = Pattern.compile("(?i).*\\b(password|passwd|pwd|secret|apikey|api_key|token)[=:][^&;]+.*");
    private static final List<String> KEY_PREFIXES = List.of("sk-", "sk_", "ghp_", "gho_", "ghs_", "github_pat_", "xoxb-",
            "xoxp-", "akia", "aiza", "glpat-");
    // 띄어쓴 글 속의 서명 토큰 — 점 셋의 낱말은 호스트 이름일 수 있어 JWT 머리(`{"` 의 base64url)로 시작할 때만 본다.
    private static final Pattern JWT_IN_TEXT = Pattern.compile("eyJ[A-Za-z0-9_-]{7,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}");
    // 숫자가 든 덩어리만 — `Bearer authentication-required` 같은 글은 값이 아니다.
    private static final Pattern BEARER_IN_TEXT = Pattern.compile(
            "(?i)\\bbearer\\s+(?=[A-Za-z._~+/=-]*[0-9])[A-Za-z0-9._~+/=-]{16,}");
    // 띄어 쓴 연결 문자열(`Server=h;User Id=u;Password=p`)의 한 마디 — 마디가 그 이름으로 시작할 때만 본다. SQL 의
    // `WHERE token = :token` 은 마디의 첫머리가 아니라 걸리지 않는다.
    private static final Pattern PASSWORD_SEGMENT = Pattern.compile(
            "(?is)\\s*(password|passwd|pwd|secret|apikey|api_key|token)\\s*=\\s*[^\\s&;].*");
    // JSON 글(Webhook 본문 template·server.json)의 `"token": "…"` — `{`·`$` 로 시작하는 값은 자리표시(`{{…}}`·`${…}`)라 보지 않는다.
    private static final Pattern QUOTED_PASSWORD_PAIR = Pattern.compile(
            "(?i)[\"'](password|passwd|pwd|secret|apikey|api_key|token)[\"']\\s*:\\s*[\"'][^\"'{$\\s][^\"']*[\"']");
    // 키 머리를 볼 낱말의 경계 — 띄어쓰기에 더해 JSON 의 따옴표·괄호·쉼표·이름 구분자. 키에는 이 글자들이 들지 않는다.
    private static final Pattern KEY_WORD_BOUNDARY = Pattern.compile("[\\s\"'`{}\\[\\](),:=]+");
    // 글 속 키 머리 뒤의 무작위 덩어리 — `sk_customer_key` 같은 SQL 식별자도 같은 머리로 시작해서, 머리만으로는 키가 아니다.
    private static final Pattern RANDOM_RUN = Pattern.compile("[A-Za-z0-9]{16,}");

    private SecretValues() {
    }

    /** 평문으로 받으면 안 되는 모양인가 — 짧은 값과 스위치·숫자는 아니다. */
    public static boolean looksSecret(String value) {
        if (value == null) {
            return false;
        }
        String v = value.strip();
        if (v.startsWith("-----BEGIN")) {
            return true;
        }
        if (v.chars().anyMatch(Character::isWhitespace)) {
            return looksSecretInText(v);
        }
        if (v.length() < 16) {
            return false;
        }
        String lower = v.toLowerCase(Locale.ROOT);
        if (KEY_PREFIXES.stream().anyMatch(lower::startsWith)) {
            return true;
        }
        if (HEX.matcher(v).matches() || JWT.matcher(v).matches() || URL_WITH_PASSWORD.matcher(v).matches()
                || PASSWORD_PAIR.matcher(v).matches()) {
            return true;
        }
        if (BASE64ISH.matcher(v).matches() && !NAME_PATH.matcher(v).matches() && v.chars().anyMatch(Character::isUpperCase)
                && v.chars().anyMatch(Character::isLowerCase) && v.chars().anyMatch(Character::isDigit)) {
            return true;
        }
        // 띄어쓰기 없는 JSON 글(`{"token":"…"}`)은 한 덩어리라 위의 통째 모양에 걸리지 않는다 — 글 속의 모양으로 다시 본다.
        return looksSecretInText(v);
    }

    // 띄어쓴 글(질문·공지 본문·SQL)에는 길고 무작위해 보이는 낱말(커밋 해시·식별자)이 섞인다 — 16진·base64 모양은 보지 않고,
    // 비밀임을 스스로 밝히는 모양(키 머리·서명 토큰·Bearer 값·비밀번호 든 URL·연결 문자열의 비밀번호 마디·JSON 의 비밀 이름 짝)만 본다.
    private static boolean looksSecretInText(String v) {
        if (BEARER_IN_TEXT.matcher(v).find() || QUOTED_PASSWORD_PAIR.matcher(v).find()) {
            return true;
        }
        for (String segment : v.split("[;&]")) {
            if (PASSWORD_SEGMENT.matcher(segment).matches()) {
                return true;
            }
        }
        for (String word : v.split("\\s+")) {
            if (JWT_IN_TEXT.matcher(word).find() || URL_WITH_PASSWORD.matcher(word).find()) {
                return true;
            }
        }
        for (String word : KEY_WORD_BOUNDARY.split(v)) {
            if (keyInText(word)) {
                return true;
            }
        }
        return false;
    }

    private static boolean keyInText(String word) {
        String lower = word.toLowerCase(Locale.ROOT);
        for (String prefix : KEY_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return RANDOM_RUN.matcher(word.substring(prefix.length())).results()
                        .anyMatch(r -> r.group().chars().anyMatch(Character::isDigit));
            }
        }
        return false;
    }

    /** @return 값 속에서 비밀처럼 생긴 첫 자리의 이름(점으로 이은 경로). 없으면 null */
    public static String firstSecretLooking(String path, Object value) {
        if (value instanceof String s) {
            return looksSecret(s) ? path : null;
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String found = firstSecretLooking(path + "." + e.getKey(), e.getValue());
                if (found != null) {
                    return found;
                }
            }
        }
        if (value instanceof Collection<?> list) {
            int i = 0;
            for (Object inner : list) {
                String found = firstSecretLooking(path + "[" + i++ + "]", inner);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
