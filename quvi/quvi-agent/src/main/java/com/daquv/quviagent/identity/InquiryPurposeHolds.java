package com.daquv.quviagent.identity;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * 사람이 고르고 quvi 가 확인한 조회 목적 — 그것을 고른 로그인 세션이 든다(web_quvi 가 HTTP 세션에 드는 것과 같다). 프로세스 메모리에만
 * 있다.
 *
 * <p>불변식: 여기 드는 것은 quvi 가 조회 목적 고르기를 확인해 돌려준 것뿐이다 — 화면이 보낸 값을 들지 않는다.
 * 그것을 고른 로그인 세션이 끝나거나 같은 사람이 새로 로그인하면 버린다(새 로그인은 들지 않은 채 시작한다). 한 사람의 두 로그인은
 * 목적 하나를 함께 쓴다.
 */
@Component
public class InquiryPurposeHolds {

    /**
     * quvi 가 확인한 고르기.
     *
     * @param loginSessionId 그것을 고른 로그인 세션
     * @param oneShot        조회마다 고르는 Universe 의 것
     */
    public record Held(String loginSessionId, String code, String name, String reason, String attributeName,
                       String reasonAttributeName, String chosenAt, boolean oneShot) {
    }

    private final Map<String, Held> held = new ConcurrentHashMap<>();

    public void hold(String userId, Held choice) {
        held.put(userId, choice);
    }

    public Optional<Held> current(String userId) {
        return Optional.ofNullable(held.get(userId));
    }

    /** 한 호출분을 가져간다 — 조회마다 고르는 Universe 의 목적은 가져가면 버린다(다음 조회는 다시 고른다). */
    public Optional<Held> take(String userId) {
        Held current = held.get(userId);
        if (current != null && current.oneShot()) {
            held.remove(userId, current);
        }
        return Optional.ofNullable(current);
    }

    public void forget(String userId) {
        held.remove(userId);
    }

    /** 로그인 세션이 끝났다 — 그 세션이 고른 것이면 버린다. */
    public void sessionEnded(String userId, String loginSessionId) {
        held.computeIfPresent(userId, (u, h) -> h.loginSessionId().equals(loginSessionId) ? null : h);
    }
}
