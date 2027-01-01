package com.daquv.quviagent.account;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * IdP 로 들어올 수 있는 사람의 도메인 — 비어 있으면 가리지 않는다. 도메인은 통째로 같아야 한다: 하위 도메인은 따로 적은 것만 통한다.
 *
 * @param domains 소문자 ASCII 도메인(국제화 도메인은 punycode)
 */
public record AllowedDomains(List<String> domains) {

    public static final AllowedDomains ANY = new AllowedDomains(List.of());

    static final String NO_VERIFIED_EMAIL = "NO_VERIFIED_EMAIL";
    static final String DOMAIN_NOT_ALLOWED = "DOMAIN_NOT_ALLOWED";
    private static final String GOOGLE = "https://accounts.google.com";
    private static final Pattern DOMAIN = Pattern.compile(
            "(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?");

    public AllowedDomains {
        domains = List.copyOf(domains);
    }

    /**
     * 사람이 적은 도메인들 — 한 항목에 쉼표나 공백으로 여럿을 적어도 되고 앞의 {@code @} 는 떼어 낸다.
     *
     * @throws IllegalArgumentException 도메인이 아닌 것이 있을 때. 글에 받은 값을 싣지 않는다
     */
    public static AllowedDomains of(Collection<String> written) {
        if (written == null) {
            return ANY;
        }
        return new AllowedDomains(written.stream().filter(w -> w != null)
                .flatMap(w -> Pattern.compile("[,\\s]+").splitAsStream(w)).filter(w -> !w.isEmpty())
                .map(w -> lower(w.startsWith("@") ? w.substring(1) : w)
                        .filter(AllowedDomains::isDomain)
                        .orElseThrow(() -> new IllegalArgumentException(
                                "an allowed domain is a whole domain such as example.com, without a wildcard")))
                .distinct().sorted().toList());
    }

    public boolean any() {
        return domains.isEmpty();
    }

    /** 이 email 의 도메인이 허용한 것인가. */
    public boolean allowsEmail(String email) {
        if (any()) {
            return true;
        }
        int at = email == null ? -1 : email.indexOf('@');
        // '@' 가 둘이면 어느 쪽이 도메인인지 읽는 쪽마다 다르다 — 받지 않는다.
        return at > 0 && at == email.lastIndexOf('@') && allows(email.substring(at + 1));
    }

    /** 이 ID token 의 사람을 들이지 않는 까닭. 들이면 비어 있다. */
    Optional<String> refusal(String issuer, JsonNode claims, boolean emailVerified) {
        if (any()) {
            return Optional.empty();
        }
        if (!emailVerified || !claims.path("email").isTextual()) {
            return Optional.of(NO_VERIFIED_EMAIL);
        }
        // Google 은 회사 주소로도 개인 계정을 만들게 해 준다 — 조직의 계정인지는 hd 만 말한다.
        boolean member = !google(issuer) || claims.path("hd").isTextual() && allows(claims.path("hd").asText());
        return member && allowsEmail(claims.path("email").asText()) ? Optional.empty() : Optional.of(DOMAIN_NOT_ALLOWED);
    }

    /** Google 의 계정 고르기 화면이 회사 계정을 앞세우게 하는 {@code hd} 인자 — 화면을 도울 뿐 막는 것은 {@link #refusal} 이다. */
    Optional<String> googleHint(String issuer) {
        return any() || !google(issuer) ? Optional.empty() : Optional.of(domains.size() == 1 ? domains.get(0) : "*");
    }

    /** 소문자 ASCII 로 적힌 통째 도메인인가. */
    static boolean isDomain(String domain) {
        return DOMAIN.matcher(domain).matches();
    }

    private boolean allows(String domain) {
        return lower(domain).filter(domains::contains).isPresent();
    }

    private static boolean google(String issuer) {
        return GOOGLE.equals(issuer);
    }

    // ASCII 밖의 글자는 소문자로 바꾸기 전에 거른다 — 켈빈 기호(U+212A)처럼 소문자가 ASCII 글자가 되는 것이 있다.
    static Optional<String> lower(String text) {
        return text.chars().allMatch(c -> c < 128) ? Optional.of(text.toLowerCase(Locale.ROOT)) : Optional.empty();
    }
}
