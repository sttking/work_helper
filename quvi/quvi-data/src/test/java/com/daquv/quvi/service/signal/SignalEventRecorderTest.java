package com.daquv.quvi.service.signal;

import com.daquv.quvi.entity.SignalEvent;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.repository.SignalEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — 저장 경로와 {@code SignalEvent} 기록 사이의 seam. <b>사건을 못 적었다는 이유로 사용자의 저장이
 * 실패하면 안 된다.</b> 신호를 얻으려다 기능을 잃는 거래이고, 발행지는 저장·검수 같은 자기 일을
 * 하던 중이다.
 *
 * Rule: SG-I16
 */
class SignalEventRecorderTest {

    @Test
    void aFailingSignalEventWriteNeverReachesTheCaller() {
        SignalEventRepository repository = mock(SignalEventRepository.class);
        when(repository.save(any(SignalEvent.class)))
                .thenThrow(new IllegalStateException("신호 사건 쓰기 실패"));
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        SignalEventRecorder recorder = new SignalEventRecorder(transactionManager, repository);

        assertThatCode(() -> recorder.record(SignalKind.SAVED_SQL, "wf-1", 1L, "someone"))
                .doesNotThrowAnyException();
    }
}
