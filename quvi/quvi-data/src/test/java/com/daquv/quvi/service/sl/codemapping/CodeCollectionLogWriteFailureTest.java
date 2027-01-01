package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.SmartTransactionObject;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * Purpose: incident — 2026-11-29 (#8469) 수집 기록 쓰기가 던지면 함께 쓰던 트랜잭션이 rollback-only 로 찍혀, 삼킨 뒤의
 * 커밋이 UnexpectedRollbackException 으로 나가 이미 커밋된 수집이 실패로 보이고 남았다.
 */
class CodeCollectionLogWriteFailureTest {

    private static final Long COLLECTION_ID = 3L;

    private final Transactions transactions = new Transactions();
    // 흉내는 proxy 를 씌우기 전의 것에 건다 — proxy 를 거치면 흉내 거는 호출도 트랜잭션을 연다.
    private final TextStoreService textStore = mock(TextStoreService.class);
    private final CodeCollectionLog collectionLog =
            transactional(new CodeCollectionLog(transactional(textStore), mock(UniverseService.class), transactions));

    @Test
    void 기록_쓰기가_실패해도_append_는_던지지_않고_기록만_되돌린다() {
        doThrow(new DataIntegrityViolationException("duplicate key"))
                .when(textStore).write(eq(TextStoreEntityType.CODE_COLLECTION_LOG), anyString(), anyString(), any());

        assertThatCode(() -> collectionLog.append(1L, COLLECTION_ID, entry())).doesNotThrowAnyException();

        assertThat(transactions.rolledBack).isEqualTo(1);
        assertThat(transactions.committed).isZero();
    }

    @Test
    void 기록_쓰기가_성공하면_자기_트랜잭션으로_커밋된다() {
        collectionLog.append(1L, COLLECTION_ID, entry());

        assertThat(transactions.committed).isEqualTo(1);
        assertThat(transactions.rolledBack).isZero();
    }

    private static CodeCollectionLog.Entry entry() {
        return new CodeCollectionLog.Entry(LocalDateTime.now(), "user1", "SUCCESS", 5, null);
    }

    // 운영 bean 처럼 @Transactional 을 해석하는 proxy 를 거친다 — 기록 쓰기의 트랜잭션 참여가 운영과 같아야 재현된다.
    @SuppressWarnings("unchecked")
    private <T> T transactional(T target) {
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return (T) factory.getProxy();
    }

    // 참여한 쪽이 던지면 rollback-only 를 찍고, 그 트랜잭션의 커밋을 UnexpectedRollbackException 으로 바꾼다 — JPA 와 같다.
    private static final class Transactions extends AbstractPlatformTransactionManager {
        private Open current;
        int committed;
        int rolledBack;

        private static final class Open {
            boolean rollbackOnly;
        }

        private static final class Handle implements SmartTransactionObject {
            Open open;

            Handle(Open open) {
                this.open = open;
            }

            @Override
            public boolean isRollbackOnly() {
                return open != null && open.rollbackOnly;
            }

            @Override
            public void flush() {
            }
        }

        @Override
        protected Object doGetTransaction() {
            return new Handle(current);
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return ((Handle) transaction).open != null;
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            current = new Open();
            ((Handle) transaction).open = current;
        }

        @Override
        protected Object doSuspend(Object transaction) {
            Open suspended = current;
            current = null;
            return suspended;
        }

        @Override
        protected void doResume(Object transaction, Object suspendedResources) {
            current = (Open) suspendedResources;
        }

        @Override
        protected void doSetRollbackOnly(DefaultTransactionStatus status) {
            ((Handle) status.getTransaction()).open.rollbackOnly = true;
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            committed++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rolledBack++;
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            current = null;
        }
    }
}
