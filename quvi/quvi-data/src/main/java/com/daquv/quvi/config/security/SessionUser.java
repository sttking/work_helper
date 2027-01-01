package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.User;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 로그인 session 에 싣는 신원 — 사람의 id 와, 그 session 이 설 때 그 사람의 비밀번호가 마지막으로 바뀐 시각이다. 고객 WAS 는 session 을
 * 직렬화해 저장·복제하므로 JPA 엔티티를 싣지 않는다: 비밀번호 hash 가 session 저장소에 쓰이고, 엔티티에 연관관계가 생기는 순간 lazy
 * 프록시가 딸려 들어간다. 사람과 역할은 매 요청 저장소에서 읽는다.
 *
 * <p>{@code passwordChangedAt} 이 지금 저장소의 값과 다르면 그 뒤로 비밀번호가 바뀐 것이라 이 session 은 서지 않는다. 이 칸이 생기기 전에
 * 직렬화된 session 은 null 로 읽힌다 — 그 뒤로 바뀐 적이 없는 사람이면 그대로 선다.
 */
public record SessionUser(String userId, LocalDateTime passwordChangedAt) implements Serializable {

    /** 비밀번호를 바꾼 적이 없는 사람의 session. */
    public SessionUser(String userId) {
        this(userId, null);
    }

    /** 이 session 이 선 뒤로 그 사람의 비밀번호가 바뀌지 않았는가. */
    public boolean standsWith(User stored) {
        return Objects.equals(passwordChangedAt, stored.getPasswordChangedAt());
    }
}
