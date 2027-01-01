package com.daquv.quvi.service.atrest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * 사람을 거치지 않고 온 봉인된 비밀번호(age 아스키 아머, 풀면 {@code {"v":1,"slot":"<box>.<login>","password":"…"}})를 이
 * QUVI 의 키로 여는 곳. 원천 key 도 같은 형식으로 온다 — 그때는 보내도 되는 host 들({@code "hosts"})이 더 실린다. 키는 {@code quvi.security.seal-key}(env {@code QUVI_SEAL_KEY}, {@code AGE-SECRET-KEY-1…}) — 비면 봉인 값을 받지 않는다.
 *
 * <p>계약: {@link Rejected} 의 문장은 값도 푼 내용도 싣지 않는다(슬롯만 싣는다 — 풀어서 인증된 뒤의 이름이다). 푼 비밀번호는
 * 돌려받은 쪽이 평소의 비밀번호처럼 다룬다 — 이 클래스는 저장하지도 로그에 남기지도 않는다.
 */
@Slf4j
@Component
public class SealedPasswordOpener {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<byte[]> identities;

    /** 푼 비밀번호와 그것이 봉인된 슬롯 — 슬롯은 이름이라 감사 줄에 실려도 된다. */
    public record Opened(String password, String slot) {
    }

    /** 푼 원천 key 와 그것이 봉인된 슬롯·보내도 되는 host 들(소문자) — 슬롯과 host 는 이름이라 카드와 감사 줄에 실려도 된다. */
    public record OpenedKey(String key, String slot, List<String> hosts) {
    }

    /** 이 값을 받지 않는 까닭 — 그대로 거절 문장이 된다. */
    public static final class Rejected extends RuntimeException {
        Rejected(String message) {
            super(message);
        }
    }

    @Autowired
    public SealedPasswordOpener(@Value("${quvi.security.seal-key:}") String keyLine,
                                @Value("${quvi.security.seal-previous-keys:}") String previousKeyLines) {
        this(parse(keyLine, previousKeyLines));
        if (!identities.isEmpty()) {
            // 수신자 공개키는 비밀이 아니다 — 봉인하는 쪽(control-plane 의 수신자 목록)에 이것을 알려 준다.
            log.info("[seal] 봉인 값을 받는다. 수신자 공개키={}", AgeMessage.recipientOf(identities.get(0)));
        }
    }

    private SealedPasswordOpener(List<byte[]> identities) {
        this.identities = List.copyOf(identities);
    }

    /** 키가 있는 인스턴스 — 테스트와 구성 밖의 호출용. */
    public static SealedPasswordOpener withKeys(String... identityLines) {
        return new SealedPasswordOpener(Arrays.stream(identityLines).map(AgeMessage::parseIdentity).toList());
    }

    /** 봉인 값을 받지 않는 인스턴스 — 키 미설정 배포와 같다. */
    public static SealedPasswordOpener none() {
        return new SealedPasswordOpener(List.of());
    }

    private static List<byte[]> parse(String keyLine, String previousKeyLines) {
        List<byte[]> out = new ArrayList<>();
        boolean hasPrevious = previousKeyLines != null && !previousKeyLines.isBlank();
        if ((keyLine == null || keyLine.isBlank()) && hasPrevious) {
            throw new IllegalStateException("quvi.security.seal-previous-keys 가 있는데 quvi.security.seal-key 가 없습니다 — "
                    + "지금 키를 QUVI_SEAL_KEY 에 넣으세요.");
        }
        if (keyLine == null || keyLine.isBlank()) {
            return out;
        }
        try {
            out.add(AgeMessage.parseIdentity(keyLine));
            if (hasPrevious) {
                for (String part : previousKeyLines.split(",")) {
                    if (!part.isBlank()) {
                        out.add(AgeMessage.parseIdentity(part));
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            // 키 줄을 되읊지 않는다 — 개인키다.
            throw new IllegalStateException("quvi.security.seal-key·seal-previous-keys 는 age 개인키 줄(AGE-SECRET-KEY-1…)이어야 합니다.", e);
        }
        return out;
    }

    public boolean enabled() {
        return !identities.isEmpty();
    }

    /**
     * @param sealed        아스키 아머 age 메시지
     * @param expectedLogin 이 비밀번호를 쓸 계정 이름 — 슬롯의 마지막 마디와 같아야 한다
     * @throws Rejected 키가 없거나 열 수 없거나 형식이 아니거나 다른 로그인의 것일 때
     */
    public Opened open(String sealed, String expectedLogin) {
        JsonNode content = content(sealed, "password");
        String slot = content.path("slot").asText();
        String login = slot.substring(slot.lastIndexOf('.') + 1);
        if (expectedLogin == null || expectedLogin.isBlank() || !login.equals(expectedLogin)) {
            throw new Rejected("The sealed value is for slot `" + slot + "`, whose login is not this DB Source's "
                    + "dbUserId" + (expectedLogin == null || expectedLogin.isBlank() ? " (empty)" : " `" + expectedLogin + "`")
                    + ". Nothing was changed.");
        }
        return new Opened(content.path("password").asText(), slot);
    }

    /**
     * 원천 key 로 봉인된 값 — 같은 형식에 {@code "hosts": ["api.example.org", …]} 가 더 있다.
     *
     * @param sentTo 이 key 를 보낼 host 들 — 모두 봉인이 적어 온 host 여야 한다(대소문자 무시, host 전체가 같아야 한다)
     * @throws Rejected 키가 없거나 열 수 없거나 형식이 아니거나 hosts 가 없거나 적히지 않은 host 로 갈 때
     */
    public OpenedKey openKey(String sealed, Collection<String> sentTo) {
        JsonNode content = content(sealed, "source key");
        String slot = content.path("slot").asText();
        JsonNode listed = content.path("hosts");
        if (listed.isMissingNode() || listed.isNull()) {
            throw new Rejected("The sealed value for slot `" + slot + "` names no hosts, so it is not a source key's "
                    + "(a DB Source password's has none): a source key is sealed with the hosts it may be sent to, "
                    + "as \"hosts\": [\"api.example.org\"]. Nothing was changed.");
        }
        List<String> hosts = new ArrayList<>();
        if (listed.isArray()) {
            for (JsonNode h : listed) {
                if (h.isTextual() && !h.asText().isBlank()) {
                    hosts.add(h.asText().strip().toLowerCase(Locale.ROOT));
                }
            }
        }
        if (hosts.isEmpty() || hosts.size() != listed.size()) {
            throw badContent();
        }
        List<String> unlisted = sentTo == null ? List.of() : sentTo.stream()
                .map(h -> h == null ? "" : h.toLowerCase(Locale.ROOT)).filter(h -> !hosts.contains(h)).toList();
        if (sentTo == null || sentTo.isEmpty() || !unlisted.isEmpty()) {
            throw new Rejected("The sealed value for slot `" + slot + "` may be sent to " + hosts + " only, and this "
                    + "Pipeline sends its source key to " + (unlisted.isEmpty() ? "no address" : unlisted)
                    + ". Nothing was changed.");
        }
        return new OpenedKey(content.path("password").asText(), slot, List.copyOf(hosts));
    }

    // 두 쓰임이 같이 지나는 곳 — 키·복호·형식(v1, slot, password)까지. 무엇에 묶였는가(login·hosts)는 부른 쪽이 잰다.
    private JsonNode content(String sealed, String typedInstead) {
        if (!enabled()) {
            throw new Rejected("This deployment takes no sealed values (no seal key is set): the person types the "
                    + typedInstead + " on the card.");
        }
        byte[] plain;
        try {
            plain = AgeMessage.decrypt(sealed, identities);
        } catch (AgeMessage.Unreadable e) {
            throw new Rejected("The sealed value could not be opened with this deployment's seal key: it is not an age "
                    + "message sealed to this key, or it was damaged. Nothing was changed.");
        }
        JsonNode content;
        try {
            content = JSON.readTree(new String(plain, StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw badContent();
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
        if (content == null || !content.isObject() || !content.path("v").isInt() || content.path("v").asInt() != 1
                || !content.path("slot").isTextual() || !content.path("password").isTextual()
                || content.path("password").asText().isEmpty()) {
            throw badContent();
        }
        return content;
    }

    private static Rejected badContent() {
        return new Rejected("The sealed value opened, but it is not version 1 of the sealed password format "
                + "({\"v\":1,\"slot\":…,\"password\":…}, for a source key with \"hosts\":[…] of host names). Nothing was changed.");
    }
}
