package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.User;

import java.util.Set;

/**
 * 기본 Universe 가 있는 배포에서 미등록 id 가 서는 자리 — 역할 없는 비영속 사용자. 앞단이 인증한 신원(API key + 헤더)과 그 신원이
 * 남긴 결과를 여는 링크가 같은 사람을 같은 모양으로 세워야 한다.
 */
public final class VirtualCustomer {

    private VirtualCustomer() {
    }

    public static QuviUserDetails of(String userId) {
        return new QuviUserDetails(User.builder()
                .userId(userId)
                .userNm(userId)
                .build(), Set.of());
    }
}
