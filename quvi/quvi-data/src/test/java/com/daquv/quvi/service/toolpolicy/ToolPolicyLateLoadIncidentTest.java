package com.daquv.quvi.service.toolpolicy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: incident — 2026-11-28 (#8386): 커밋 전에 시작한 Tool Policy load 가 커밋 뒤에 끝나 옛 정책을 캐시에 다시 들여,
 * 저장한 숨김·거부가 이 instance 에서 {@code CACHE_MILLIS} 동안 집행되지 않을 수 있었다.
 *
 * <p>load 가 text_store 를 읽는 도중에 저장 트랜잭션이 끝나는 순서를 읽기 답 안에서 afterCompletion 을 불러 만든다.
 */
@ExtendWith(MockitoExtension.class)
class ToolPolicyLateLoadIncidentTest {

    private static final String TOOL = "ToolPolicyLateLoadProbe";
    private static final String NONE = "{\"defaultAllow\":true,\"tools\":{}}";

    @Mock private TextStoreService textStoreService;
    @Mock private UserRepository userRepository;
    @Mock private UserRoleService userRoleService;
    @Mock private SettingService settingService;
    @Mock private CheckpointVersionService versions;
    @Mock private NamedLock namedLock;
    @Spy private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private ToolPolicyService service;

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aLoadThatStartedBeforeTheCommitDoesNotRefillTheCacheWithTheOldPolicy() {
        AtomicReference<String> stored = new AtomicReference<>(NONE);
        AtomicBoolean commitDuringNextRead = new AtomicBoolean();
        when(textStoreService.read(any(), anyString(), anyString())).thenAnswer(inv -> {
            String seen = stored.get();
            if (commitDuringNextRead.getAndSet(false)) {
                stored.set(savedBody());
                TransactionSynchronizationManager.getSynchronizations()
                        .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
            }
            return seen;
        });

        TransactionSynchronizationManager.initSynchronization();
        service.put(TOOL, new ToolPolicyService.Policy(List.of("UNIVERSE_ADMIN"), List.of(), List.of(), null));
        stored.set(NONE);
        commitDuringNextRead.set(true);

        assertThat(service.check(null, TOOL).allowed()).isTrue();

        assertThat(service.check(null, TOOL).allowed()).isFalse();
    }

    private static String savedBody() {
        return "{\"defaultAllow\":true,\"tools\":{\"" + TOOL
                + "\":{\"roles\":[\"UNIVERSE_ADMIN\"],\"universeIds\":[],\"users\":[],\"denyMessage\":null,\"hidden\":false}}}";
    }
}
