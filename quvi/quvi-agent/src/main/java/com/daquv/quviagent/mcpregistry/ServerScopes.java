package com.daquv.quviagent.mcpregistry;

import java.util.Locale;
import java.util.regex.Pattern;

import com.daquv.quviagent.permission.Permission;

/**
 * 등록한 MCP Server 가 알린 scope 와 그것이 quring 안에서 갖는 Permission 이름의 짝. scope 는 서버의 말이라 quring 이 꼴을 정하지
 * 않는다(RFC 9728 의 {@code scopes_supported}) — Permission 이름은 quring 이 서버의 등록 이름 아래에 만든다.
 *
 * <p>불변식: 이름은 scope 와 등록 이름만으로 정해진다 — 같은 입력은 늘 같은 이름이라 저장하지 않는다.
 */
final class ServerScopes {

    /** RFC 6749 의 scope-token — 공백·따옴표·역슬래시·ASCII 밖의 글자가 없다. */
    private static final Pattern TOKEN = Pattern.compile("[\\x21\\x23-\\x5B\\x5D-\\x7E]+");
    private static final Pattern PERMISSION_FORM = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*){2,}");
    static final int SCOPE_MAX = 100;

    private ServerScopes() {
    }

    /** @return scope 가 서버가 알릴 수 있는 낱말인가 */
    static boolean isToken(String scope) {
        return scope != null && scope.length() <= SCOPE_MAX && TOKEN.matcher(scope).matches();
    }

    /**
     * 그 서버의 그 scope 를 가리키는 Permission 이름. 서버의 등록 이름으로 시작하는 {@code <이름>.<대상>.<행위>} 꼴 scope 는 그대로이고,
     * 그 밖의 것은 {@code <이름>.scope.<scope 를 소문자 영숫자와 '-' 로 고친 것>} 이다.
     *
     * @throws IllegalArgumentException 이름이 Permission 이 될 수 없다(고칠 글자가 없거나 100자를 넘는다)
     */
    static String permission(String server, String scope) {
        String name = scope.startsWith(server + ".") && PERMISSION_FORM.matcher(scope).matches()
                ? scope : server + ".scope." + slug(scope);
        // Permission 의 꼴 규칙(길이 포함)이 곧 이 이름의 규칙이다.
        new Permission(name, "-");
        return name;
    }

    private static String slug(String scope) {
        String slug = scope.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (slug.isEmpty()) {
            throw new IllegalArgumentException("a scope with nothing to name it by: " + scope);
        }
        return Character.isLetter(slug.charAt(0)) ? slug : "s" + slug;
    }
}
