package com.daquv.quvi.service.auth;

import com.daquv.quvi.repository.ApiKeyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 평문으로 남은 옛 행 하나를 해시로 옮긴다 — 행마다 자기 트랜잭션이라 한 행의 실패가 나머지를 막지 않는다. */
@Component
@RequiredArgsConstructor
public class ApiKeyHashAdopter {

    private final ApiKeyRepository apiKeyRepository;

    /** 이미 옮긴 행이면 아무것도 하지 않는다(다른 instance 가 먼저 옮겼을 수 있다). */
    @Transactional
    public void adopt(Long id, String token) {
        apiKeyRepository.findById(id)
                .filter(key -> key.getKeyHash() == null)
                .ifPresent(key -> key.adopt(token));
    }
}
