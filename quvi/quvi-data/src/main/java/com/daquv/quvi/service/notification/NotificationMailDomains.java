package com.daquv.quvi.service.notification;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;

import java.net.IDN;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 메일 받는 곳 주소의 허용 도메인. 목록이 비면 제한이 없고, 차 있으면 주소의 도메인이 목록의 한 줄과 정확히 같아야 한다 —
 * 하위 도메인은 따로 적어야 한다.
 */
final class NotificationMailDomains {

    static final int MAX_DOMAINS = 50;

    private static final Pattern DOMAIN = Pattern.compile(
            "(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?");

    private NotificationMailDomains() {
    }

    /** @throws IllegalArgumentException 도메인이 아닌 줄 — 사유가 메시지다 */
    static List<String> normalized(List<String> raw) {
        Set<String> out = new LinkedHashSet<>();
        for (String r : raw == null ? List.<String>of() : raw) {
            if (r == null || r.isBlank()) continue;
            String d = ascii(r);
            if (d == null || !DOMAIN.matcher(d).matches()) {
                throw new IllegalArgumentException("not a mail domain: " + r.strip());
            }
            out.add(d);
        }
        if (out.size() > MAX_DOMAINS) throw new IllegalArgumentException("at most " + MAX_DOMAINS + " allowed domains");
        return List.copyOf(out);
    }

    /**
     * @return 허용 밖 주소의 도메인을 적은 사유. 목록이 비었거나 모두 안이면 null. 읽지 못하는 주소는 밖으로 본다.
     */
    static String outside(List<String> allowed, List<String> addresses) {
        List<String> outside = outsideDomains(allowed, addresses);
        return outside.isEmpty() ? null : "addresses outside the allowed mail domains: " + String.join(", ", outside);
    }

    /** @return 허용 밖 주소의 도메인(읽지 못하는 주소는 {@code (unreadable address)}). 목록이 비었거나 모두 안이면 빈 목록 */
    static List<String> outsideDomains(List<String> allowed, List<String> addresses) {
        if (allowed == null || allowed.isEmpty()) return List.of();
        Set<String> outside = new LinkedHashSet<>();
        for (String a : addresses == null ? List.<String>of() : addresses) {
            String domain = domainOf(a);
            if (domain == null) {
                outside.add("(unreadable address)");
            } else if (!allowed.contains(domain)) {
                outside.add(domain);
            }
        }
        return List.copyOf(outside);
    }

    // "이름 <a@b.com>" 꼴도 받는 곳 주소로 저장된다 — 문자열의 마지막 @ 뒤가 아니라 파싱한 주소의 도메인을 본다.
    private static String domainOf(String address) {
        if (address == null) return null;
        String plain;
        try {
            plain = new InternetAddress(address, true).getAddress();
        } catch (AddressException e) {
            return null;
        }
        int at = plain == null ? -1 : plain.lastIndexOf('@');
        return at < 0 ? null : ascii(plain.substring(at + 1));
    }

    // 대소문자와 IDN(한글 도메인)을 punycode 한 표기로 맞춘다 — 같은 도메인이 표기만 달라 밖으로 읽히지 않게.
    private static String ascii(String raw) {
        String s = raw.strip();
        if (s.startsWith("@")) s = s.substring(1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        try {
            return IDN.toASCII(s, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
