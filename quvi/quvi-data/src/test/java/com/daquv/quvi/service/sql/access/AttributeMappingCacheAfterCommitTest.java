package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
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
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: incident — 2026-10-29 리뷰(#2551): 속성 이름 매핑 저장이 커밋 전에 캐시를 비워, 그 사이 들어온 읽기가
 * 옛 매핑을 다시 캐시하고 다음 저장까지 모든 요청이 옛 이름으로 풀릴 수 있었다.
 *
 * <p>저장된 칸은 커밋 전까지 옛 값을 돌려주는 것으로 흉내 내고, 커밋은 그 값을 바꾼 뒤 afterCommit 을 부른다.
 */
@ExtendWith(MockitoExtension.class)
class AttributeMappingCacheAfterCommitTest {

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

    private final AtomicReference<String> committed = new AtomicReference<>(OLD);

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 저장과_커밋_사이의_읽기는_옛_매핑을_남기지_않는다() {
        when(universeConfigRepository.findById(any())).thenAnswer(inv -> row(committed.get()));
        assertThat(nameOf(service.current())).isEqualTo("deptCd");

        TransactionSynchronizationManager.initSynchronization();
        service.save(mappingTo("teamCd"));
        assertThat(nameOf(service.current())).isEqualTo("deptCd");
        commit();

        assertThat(nameOf(service.current())).isEqualTo("teamCd");
    }

    @Test
    void 커밋을_사이에_둔_읽기는_읽은_옛_값을_캐시하지_않는다() {
        TransactionSynchronizationManager.initSynchronization();
        when(universeConfigRepository.findById(any())).thenReturn(row(OLD));
        service.save(mappingTo("teamCd"));

        // 읽기가 옛 값을 읽은 뒤, 그 값을 캐시하기 전에 저장이 커밋된다.
        doAnswer(inv -> {
            String read = committed.get();
            commit();
            return row(read);
        }).when(universeConfigRepository).findById(any());
        assertThat(nameOf(service.current())).isEqualTo("deptCd");

        doAnswer(inv -> row(committed.get())).when(universeConfigRepository).findById(any());
        assertThat(nameOf(service.current())).isEqualTo("teamCd");
    }

    private void commit() {
        committed.set(NEW);
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationUtils.invokeAfterCommit(synchronizations);
    }

    private static Optional<UniverseConfig> row(String mapping) {
        return Optional.of(UniverseConfig.builder().universeId(UniverseConfig.DEPLOYMENT_ROW_ID)
                .attributeMapping(mapping).build());
    }

    private static AttributeMappingDto mappingTo(String name) {
        return new AttributeMappingDto(List.of(new AttributeMappingDto.Entry("orgCode", name, false)));
    }

    private static String nameOf(AttributeMappingDto mapping) {
        return mapping.entries().get(0).name();
    }
}
