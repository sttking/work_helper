package com.daquv.quvi.service.toolpolicy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: property — 다른 instance 가 저장한 Tool Policy 는 재기동 없이 {@code CACHE_MILLIS} 안에 이 instance 의 판정에 쓰이고,
 * 그 전에는 들고 있던 정책으로 판정한다.
 *
 * <p>다른 instance 의 저장은 이 서비스를 거치지 않고 text_store 의 값만 바꾸는 것으로 흉내 낸다. 정책이 걸린 tool 은 행위자를
 * 모르면 막히므로, 정책이 판정에 쓰였는지를 사용자 행 없이 가른다.
 */
@ExtendWith(MockitoExtension.class)
class ToolPolicyCacheExpiresTest {

    private static final String TOOL = "ToolPolicyCacheExpiresProbe";
    private static final String NONE = "{\"defaultAllow\":true,\"tools\":{}}";
    private static final String ADMINS_ONLY = "{\"defaultAllow\":true,\"tools\":{\"" + TOOL
            + "\":{\"roles\":[\"UNIVERSE_ADMIN\"],\"universeIds\":[],\"users\":[],\"denyMessage\":null,\"hidden\":false}}}";

    @Mock private TextStoreService textStoreService;
    @Mock private UserRepository userRepository;
    @Mock private UserRoleService userRoleService;
    @Mock private SettingService settingService;
    @Mock private CheckpointVersionService versions;
    @Mock private NamedLock namedLock;
    @Spy private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private ToolPolicyService service;

    private final AtomicReference<String> stored = new AtomicReference<>(NONE);
    private final long[] now = {1_000_000};

    @BeforeEach
    void setUp() {
        service.clock = () -> now[0];
        when(textStoreService.read(any(), anyString(), anyString())).thenAnswer(inv -> stored.get());
    }

    @Test
    void anotherInstancesSaveIsEnforcedOnceTheCacheWindowPasses() {
        assertThat(service.check(null, TOOL).allowed()).isTrue();

        stored.set(ADMINS_ONLY);
        now[0] += ToolPolicyService.CACHE_MILLIS;
        assertThat(service.check(null, TOOL).allowed()).isTrue();

        now[0] += 1;
        assertThat(service.check(null, TOOL).allowed()).isFalse();
    }
}
