package com.daquv.quvi.service.announcement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.daquv.quvi.dto.announcement.AnnouncementDto;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: property — 배너 조회는 TTL 안에서 text_store 를 다시 읽지 않고(공지가 없는 배포도), 다른 instance 의 저장은
 * TTL 이 지나면 보이며, 롤백된 저장의 목록은 캐시에 남지 않는다.
 *
 * <p>다른 instance 의 저장은 이 서비스를 거치지 않고 text_store 의 값만 바꾸는 것으로 흉내 낸다.
 */
@ExtendWith(MockitoExtension.class)
class AnnouncementBannerCacheTest {

    @Mock
    private TextStoreService textStoreService;

    @Mock
    private NamedLock namedLock;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private AnnouncementService service;

    private final AtomicReference<String> items = new AtomicReference<>();
    private final AtomicInteger reads = new AtomicInteger();
    private final long[] now = {0};

    @BeforeEach
    void setUp() {
        service.nanoClock = () -> now[0];
        when(textStoreService.read(any(), anyString(), anyString())).thenAnswer(inv -> {
            reads.incrementAndGet();
            return "items".equals(inv.getArgument(2)) ? items.get() : null;
        });
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 공지가_없는_배포의_배너_조회는_TTL_안에서_text_store_를_다시_읽지_않는다() {
        assertThat(service.current()).isNull();
        int first = reads.get();

        advanceMillis(AnnouncementService.CACHE_MILLIS - 1);
        assertThat(service.current()).isNull();
        assertThat(reads.get()).isEqualTo(first);

        advanceMillis(1);
        assertThat(service.current()).isNull();
        assertThat(reads.get()).isGreaterThan(first);
    }

    @Test
    void 다른_instance_의_저장은_TTL_이_지나면_배너에_보인다() {
        assertThat(service.current()).isNull();

        items.set(liveItems("maintenance tonight"));
        advanceMillis(AnnouncementService.CACHE_MILLIS - 1);
        assertThat(service.current()).isNull();

        advanceMillis(1);
        assertThat(service.current()).extracting(AnnouncementDto::message).isEqualTo("maintenance tonight");
    }

    @Test
    void 롤백된_저장이_남긴_목록은_캐시에_남지_않는다() {
        TransactionSynchronizationManager.initSynchronization();
        service.create(null, "info", "rolled back", null, null, "alice");

        // 저장한 트랜잭션 안의 읽기는 아직 커밋 안 된 목록을 본다.
        items.set(liveItems("rolled back"));
        assertThat(service.current()).extracting(AnnouncementDto::message).isEqualTo("rolled back");

        items.set(null);
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationUtils.invokeAfterCompletion(synchronizations,
                TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(service.current()).isNull();
    }

    private void advanceMillis(long millis) {
        now[0] += TimeUnit.MILLISECONDS.toNanos(millis);
    }

    private static String liveItems(String message) {
        String start = Instant.now().minusSeconds(60).toString();
        return "[{\"id\":1,\"groupId\":null,\"level\":\"info\",\"message\":\"" + message + "\",\"startsAt\":\"" + start
                + "\",\"endsAt\":null,\"createdAt\":\"" + start + "\",\"createdBy\":\"alice\",\"updatedAt\":\"" + start
                + "\",\"updatedBy\":\"alice\",\"endedBy\":null}]";
    }
}
