package com.daquv.quviagent.session;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Canvas 문서를 frame 의 주소로 한 번 내주는 자리 — 화면이 srcdoc 으로 그리면 셸의 정책을 물려받아 페이지의 script 가 막히므로,
 * 문서를 여기 맡기고 받은 주소를 frame 에 건다. 맡길 때 호출자는 확인되고(작업 공간 주인), 꺼낼 때는 주소의 토큰 하나가 전부다.
 *
 * <p>토큰은 한 번만 문서를 내주고 {@link #TTL_MS} 안에만 산다. 이 JVM 의 메모리에만 있어, 여러 instance 앞에서는 맡긴 곳이 꺼내는
 * 곳이어야 한다.
 */
final class CanvasFrames {

    static final long TTL_MS = 60_000L;
    static final int MAX_BYTES = 12 * 1024 * 1024;
    static final int MAX_PER_PERSON = 16;
    static final long MAX_TOTAL_BYTES = 96L * 1024 * 1024;

    private static final SecureRandom RANDOM = new SecureRandom();

    private record Held(String person, String html, int bytes, long expiresAt) {
    }

    private final Clock clock;
    private final Map<String, Held> held = new HashMap<>();
    private long heldBytes;

    CanvasFrames(Clock clock) {
        this.clock = clock;
    }

    /**
     * @return 토큰. 사람 몫이나 전체 몫이 찼으면 empty
     * @throws IllegalArgumentException 문서가 {@link #MAX_BYTES} 를 넘는다
     */
    synchronized Optional<String> put(String person, String html) {
        int bytes = html.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_BYTES) {
            throw new IllegalArgumentException("The page is larger than " + MAX_BYTES + " bytes.");
        }
        sweep();
        long mine = held.values().stream().filter(h -> h.person.equals(person)).count();
        if (mine >= MAX_PER_PERSON || heldBytes + bytes > MAX_TOTAL_BYTES) {
            return Optional.empty();
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        held.put(token, new Held(person, html, bytes, clock.millis() + TTL_MS));
        heldBytes += bytes;
        return Optional.of(token);
    }

    /** 문서를 내주고 지운다 — 같은 토큰으로는 두 번 받지 못한다. */
    synchronized Optional<String> take(String token) {
        Held taken = held.remove(token);
        if (taken == null) {
            return Optional.empty();
        }
        heldBytes -= taken.bytes;
        return taken.expiresAt > clock.millis() ? Optional.of(taken.html) : Optional.empty();
    }

    private void sweep() {
        long now = clock.millis();
        List<String> expired = new ArrayList<>();
        held.forEach((token, h) -> {
            if (h.expiresAt <= now) {
                expired.add(token);
            }
        });
        for (String token : expired) {
            heldBytes -= held.remove(token).bytes;
        }
    }
}
