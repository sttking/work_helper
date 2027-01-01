package com.daquv.quviagent.ops.log;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 로그 줄에 실려 온 비밀값을 읽는 응답에서 가린다 — GetAgentLog 가 ring 의 줄을 내기 전에 건다. 줄을 만든 쪽(quring-agent 든 quring-web 이든)이
 * 비밀을 적었더라도 읽는 사람·에이전트에게 닿지 않게 하는 마지막 문이라, 소스를 가리지 않고 모든 줄에 같이 적용한다.
 *
 * <p>함정: 명령(grep·sed 등)은 가린 뒤의 줄에 돌려야 한다 — 가리기 전 줄에 돌리면 {@code grep -o} 로 값을 되살릴 수 있다.
 * 키 이름은 값 바로 앞에서 끝날 때만 본다({@code token=} 은 가리고 {@code inputTokens=} 은 가리지 않는다) — 토큰 수 같은 숫자 값까지
 * 가리면 운영에 쓸 수 없다. {@code key=}·{@code code=} 도 같은 까닭으로 주소의 파라미터일 때만 가린다.
 */
public final class LogSecretMasker {

    static final String MASK = "***";

    private static final int FLAGS = Pattern.CASE_INSENSITIVE;

    // Authorization 헤더 값·Bearer/Basic 자격
    private static final Pattern SCHEME = Pattern.compile("\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]{8,}", FLAGS);

    // 서명된 토큰(JWT)·제품 License·흔한 공급자 key 모양
    private static final Pattern TOKEN_SHAPES = Pattern.compile(
            "\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]*"
                    + "|\\bQVL1\\.[A-Za-z0-9._-]+"
                    + "|\\bsk-[A-Za-z0-9_-]{16,}"
                    + "|\\bgh[pousr]_[A-Za-z0-9]{20,}"
                    + "|\\bAKIA[0-9A-Z]{16}\\b");

    // X-Trigger-Key · x-trigger-key · Ocp-Apim-Subscription-Key — 소문자 이름은 x- 로 시작할 때만 본다(cache-key= 같은 운영 값은 남긴다)
    // key 로 끝난 자리에서만 앞을 되짚는다 — 앞에서부터 이름을 훑으면 하이픈이 많은 긴 줄에서 몇 초가 걸린다
    private static final String HEADER_KEY = "key(?<=(?<![a-z0-9])x-(?:[a-z0-9-]{0,40}-)?key)|(?-i:-Key(?<=[A-Za-z0-9]-Key))";

    private static final String SECRET_WORD = "[A-Za-z0-9_.-]*(?:password|passwd|pwd|secret|api[-_]?key|access[-_]?key"
            + "|private[-_]?key|token|authorization|credentials?|" + HEADER_KEY + ")";
    private static final String SECRET_NAME = "\\b(" + SECRET_WORD;

    // 닫는 따옴표(그룹 3) — 여는 것(그룹 2)과 같고 이스케이프되지 않은 것. 값이 역슬래시로 끝나면 그 앞이 역슬래시 짝이다("a\\")
    private static final String CLOSING_QUOTE = "(?:(?<!\\\\)|(?!\\\\)(?<=(?<!\\\\)(?:\\\\\\\\){1,8}))(\\2)";

    // 여는 따옴표와 같은 것이 닫는 곳까지 — 빈 값은 두고, 잘려서 닫는 따옴표가 없으면 줄 끝까지
    private static final String TO_CLOSING_QUOTE = "(?!\\2)[^\\r\\n]+?(?:" + CLOSING_QUOTE + "|(?=[\\r\\n]|\\z))";

    // 같은 따옴표로 값을 여는 다음 비밀 이름
    private static final String NEXT_SECRET = "\\b" + SECRET_WORD + "\\s*[:=]\\s*\\2(?![\\s,;&}\\])]|\\z)";

    // "apiKey": "…" · \"password\":\"…\" (JSON 안에 문자열로 실린 JSON)
    private static final Pattern QUOTED_NAME = Pattern.compile(
            SECRET_NAME + "\\\\*[\"']\\s*[:=]\\s*(\\\\*[\"']))" + TO_CLOSING_QUOTE, FLAGS);

    // password="…" — 바로 뒤가 공백·구분자면 여는 따옴표가 아니라 바깥 글을 닫는 따옴표다. 다른 글자가 와도 그럴 수 있어
    // ("no token:") password="…") 다음 비밀 이름 앞에서 멈춘다 — 그 이름을 삼키면 다음 비밀이 남는다
    private static final Pattern QUOTED_VALUE = Pattern.compile(
            SECRET_NAME + "\\s*[:=]\\s*(\\\\*[\"']))(?![\\s,;&}\\]])(?!\\2|" + NEXT_SECRET + ")[^\\r\\n]+?(?:" + CLOSING_QUOTE
                    + "|(?=[\\r\\n]|\\z|" + NEXT_SECRET + "))", FLAGS);

    // password=… · client_secret: … · "token": 123
    private static final Pattern BARE_VALUE = Pattern.compile(
            SECRET_NAME + "(?:\\\\*[\"'])?\\s*[:=]\\s*)(?!\\\\*[\"'])[^\\s,;&\"'}\\]]+?(?=\\\\*(?:[\\s,;&\"'}\\]]|\\z))", FLAGS);

    // Digest·AWS4-HMAC-SHA256 처럼 scheme 뒤에 이어지는 name=value 목록의 한 항목
    private static final String AUTH_PARAMETER = "[\\w-]+=(?:\\\\*\"[^\"\\r\\n]*\"|[^\\s,\"'}\\]]*)";

    // scheme 다음 낱말이 비밀 이름이면(authorization: denied password: …) 자격이 아니다 — 그 이름을 삼키면 뒤의 값이 남는다
    private static final String AUTH_CREDENTIAL = "(?!" + SECRET_WORD + "(?:\\\\*[\"'])?\\s*[:=])[^\\s,;&\"'}\\]]+";

    // Authorization: <scheme> <자격> — scheme 이 무엇이든 자격까지 가린다. authorization=… 뒤의 name=value 는 로그의 다음 항목이라 남긴다.
    // 목록은 possessive(*+)로 잇는다 — 되돌아갈 수 있는 묶음 반복은 긴 줄에서 스택을 넘긴다
    private static final Pattern AUTHORIZATION = Pattern.compile(
            "(\\b[a-z0-9_.-]*authorization(?:\\\\*[\"'])?\\s*(?:[:=]\\s*\\[|:)\\s*)[a-z][a-z0-9_-]*[ \\t]+(?:"
                    + AUTH_PARAMETER + "(?:\\s*,\\s*" + AUTH_PARAMETER + ")*+|" + AUTH_CREDENTIAL + ")"
                    + "|(\\b[a-z0-9_.-]*authorization\\s*=\\s*)[a-z][a-z0-9_-]*[ \\t]+(?![\\w-]+=[^=\\s])" + AUTH_CREDENTIAL, FLAGS);

    // …?key=… · …&ticket=… · …?code=…  — 흔한 낱말이라 주소의 파라미터일 때만 본다(JSON 이 &를 유니코드로 적은 것도 본다)
    private static final Pattern ADDRESS_PARAMETER = Pattern.compile(
            "((?:[?&#]|&amp;|\\\\u0026)(?:key|(?:service|subscription)[-_]?key|ticket|code|code_verifier|sig|(?:[a-z-]+-)?signature)=)"
                    + "[^&#\\s\"'<>\\\\]+", FLAGS);

    // 비밀번호에 든 @ — 호스트 앞의 마지막 @ 까지 잇는다
    private static final String TO_LAST_AT = "@(?:[^\\s/\"'<>]*@)?";

    // scheme://user:password@host · scheme://:password@host — 비밀번호에 / 가 있어도 보되, host:8080/…@… 의 포트는 비밀번호가 아니다
    private static final Pattern URL_CREDENTIAL = Pattern.compile(
            "(://[^/\\s:@]*:)(?:[^@\\s/]+|(?!\\d+[/,;?#])[^@\\s\"'<>]+)" + TO_LAST_AT);

    // jdbc:oracle:thin:user/password@host
    private static final Pattern ORACLE_CREDENTIAL = Pattern.compile(
            "(jdbc:oracle:[a-z0-9]+:[^/\\s@\"']+/)[^@\\s]+" + TO_LAST_AT, FLAGS);

    private LogSecretMasker() {}

    public static String mask(String line) {
        if (line == null || line.isEmpty()) {
            return line;
        }
        String masked = SCHEME.matcher(line).replaceAll("$1 " + MASK);
        masked = TOKEN_SHAPES.matcher(masked).replaceAll(MASK);
        masked = QUOTED_NAME.matcher(masked).replaceAll("$1" + MASK + "$3");
        masked = QUOTED_VALUE.matcher(masked).replaceAll("$1" + MASK + "$3");
        masked = AUTHORIZATION.matcher(masked).replaceAll(found -> (found.group(1) != null ? "$1" : "$2") + MASK);
        masked = BARE_VALUE.matcher(masked).replaceAll("$1" + MASK);
        masked = ADDRESS_PARAMETER.matcher(masked).replaceAll("$1" + MASK);
        masked = ORACLE_CREDENTIAL.matcher(masked).replaceAll("$1" + MASK + "@");
        return URL_CREDENTIAL.matcher(masked).replaceAll("$1" + MASK + "@");
    }

    public static List<String> mask(List<String> lines) {
        List<String> masked = new ArrayList<>(lines.size());
        for (String line : lines) {
            masked.add(mask(line));
        }
        return masked;
    }
}
