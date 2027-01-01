package com.daquv.quvi.service.auth;

import com.daquv.quvi.repository.ApiKeyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class ApiKeyLastUsedUpdater {

    static final Duration TOUCH_INTERVAL = Duration.ofMinutes(1);

    private final ApiKeyRepository quviApiKeyRepository;

    @Async("dbExecutor")
    @Transactional
    public void updateLastUsedAt(Long apiKeyId) {
        LocalDateTime now = LocalDateTime.now();
        quviApiKeyRepository.touchLastUsedAt(apiKeyId, now, now.minus(TOUCH_INTERVAL));
    }
}
