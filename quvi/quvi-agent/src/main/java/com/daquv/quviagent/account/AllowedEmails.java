package com.daquv.quviagent.account;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 허용 도메인({@link AllowedDomains}) 밖에서 한 사람씩 들이는 email. 주소는 통째로 같아야 하고 대소문자만 가리지 않는다 — 점이나
 * {@code +} 뒤를 접으면 IdP 가 다른 사람으로 보는 주소가 같아질 수 있다.
 *
 * @param emails 소문자 ASCII 주소
 */
public record AllowedEmails(List<String> emails) {

    public static final AllowedEmails NONE = new AllowedEmails(List.of());

    // 계정 id 의 길이 — 첫 로그인이 이 주소를 id 로 하는 계정을 만든다.
    private static final int MAX_LENGTH = 100;
    private static final Pattern LOCAL = Pattern.compile("[a-z0-9.!#$%&'*+/=?^_`{|}~-]+");

    public AllowedEmails {
        emails = List.copyOf(emails);
    }

    /**
     * 사람이 적은 주소들 — 한 항목에 쉼표나 공백으로 여럿을 적어도 된다.
     *
     * @throws IllegalArgumentException 주소가 아닌 것이 있을 때. 글에 받은 값을 싣지 않는다
     */
    public static AllowedEmails of(Collection<String> written) {
        if (written == null) {
            return NONE;
        }
        return new AllowedEmails(written.stream().filter(w -> w != null)
                .flatMap(w -> Pattern.compile("[,\\s]+").splitAsStream(w)).filter(w -> !w.isEmpty())
                .map(w -> normal(w).orElseThrow(() -> new IllegalArgumentException(
                        "an allowed email is one whole address such as someone@example.com, at most " + MAX_LENGTH
                                + " characters, without a wildcard")))
                .distinct().sorted().toList());
    }

    public boolean contains(String email) {
        return email != null && normal(email).filter(emails::contains).isPresent();
    }

    /** 이 목록에 있고 {@code next} 에는 없는 것. */
    public AllowedEmails without(AllowedEmails next) {
        return new AllowedEmails(emails.stream().filter(e -> !next.emails.contains(e)).toList());
    }

    private static Optional<String> normal(String email) {
        int at = email.indexOf('@');
        if (at < 1 || email.length() > MAX_LENGTH) {
            return Optional.empty();
        }
        // '*' 는 주소에 쓸 수 있는 글자지만 사람은 "누구나" 로 적는다 — 말없이 아무도 들이지 않는 줄이 되지 않게 거절한다.
        return AllowedDomains.lower(email).filter(e -> !e.contains("*") && LOCAL.matcher(e.substring(0, at)).matches()
                && AllowedDomains.isDomain(e.substring(at + 1)));
    }
}
