package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: incident — 2026-11-21 리뷰(#6215): 속성 이름 매핑 캐시는 저장한 instance 의 커밋만 비워, 다른 instance 는 처음 읽은
 * 매핑으로 재기동까지 Request Attributes 의 이름을 바꿨다.
 *
 * <p>다른 instance 의 저장은 이 서비스를 거치지 않고 저장된 칸의 값만 바꾸는 것으로 흉내 낸다.
 */
@ExtendWith(MockitoExtension.class)
class AttributeMappingCacheExpiresTest {

    private static final String OLD = "{\"entries\":[{\"source\":\"orgCode\",\"name\":\"deptCd\",\"list\":false}]}";
    private static final String NEW = "{\"entries\":[{\"source\":\"orgCode\",\"name\":\"teamCd\",\"list\":false}]}";

    @Mock
    private UniverseConfigRepository universeConfigRepository;

    @Mock
    private CheckpointVersionService versions;

    @Mock
    private NamedLock namedLock;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private AttributeMappingService service;

    private final AtomicReference<String> stored = new AtomicReference<>(OLD);
    private final long[] now = {0};

    @BeforeEach
    void setUp() {
        service.nanoClock = () -> now[0];
        when(universeConfigRepository.findById(any())).thenAnswer(inv -> Optional.of(UniverseConfig.builder()
                .universeId(UniverseConfig.DEPLOYMENT_ROW_ID).attributeMapping(stored.get()).build()));
    }

    @Test
    void 다른_instance_의_저장은_TTL_이_지나면_이_instance_에_보인다() {
        assertThat(nameOf(service.current())).isEqualTo("deptCd");

        stored.set(NEW);
        advanceMillis(AttributeMappingService.CACHE_MILLIS - 1);
        assertThat(nameOf(service.current())).isEqualTo("deptCd");

        advanceMillis(1);
        assertThat(nameOf(service.current())).isEqualTo("teamCd");
    }

    private void advanceMillis(long millis) {
        now[0] += TimeUnit.MILLISECONDS.toNanos(millis);
    }

    private static String nameOf(AttributeMappingDto mapping) {
        return mapping.entries().get(0).name();
    }
}
