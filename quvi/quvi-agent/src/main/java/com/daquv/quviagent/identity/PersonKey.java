package com.daquv.quviagent.identity;

/**
 * 사람의 키 — quring 계정의 {@code user_id}(quring 이 찍은 토큰의 {@code sub}). 대화 소유자·참가자·작성자·설정·감사가 모두
 * 이 값을 쓴다.
 *
 * <p>계약: {@code displayName} 은 토큰의 {@code name} 을 보일 이름으로 옮긴 사본이다(없으면 null) — 사람의 같음과 인가에 쓰지
 * 않아서 {@link #equals} 도 보지 않는다.
 */
public record PersonKey(String userId, String displayName) {

    public PersonKey(String userId) {
        this(userId, null);
    }

    public PersonKey {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId is required");
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PersonKey key && userId.equals(key.userId);
    }

    @Override
    public int hashCode() {
        return userId.hashCode();
    }

    /** 저장소가 대화 소유자로 쓰는 값 — {@code user_id} 그대로다. */
    public String ownerId() {
        return userId;
    }
}
