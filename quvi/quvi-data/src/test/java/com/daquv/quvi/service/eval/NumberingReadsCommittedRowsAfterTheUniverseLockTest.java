package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.PromotionBasis;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 등록·파일 반입·삭제는 Universe 행 락을 기다린 뒤 다른 트랜잭션이 커밋한 번호를 본다. 셋 다 락보다 먼저 Version 을
 * 읽으므로, 스냅숏이 첫 조회에 고정되는 격리(MySQL·MariaDB 기본)로 열면 락 뒤의 max 와 재배치가 낡은 행을 본다. 등록의 같은 질문
 * 판정도 락 뒤의 읽기다.
 *
 * Rule: TI-C3
 */
class NumberingReadsCommittedRowsAfterTheUniverseLockTest {

    private static final Long UNIVERSE = 3L;
    private static final Long VERSION = 50L;

    private final List<Integer> isolationAtLock = new ArrayList<>();
    private final List<String> steps = new ArrayList<>();
    private EvalCrudService service;

    @BeforeEach
    void setUp() {
        EvalCaseVersionService versions = mock(EvalCaseVersionService.class);
        when(versions.requireWritableVersion(VERSION, UNIVERSE)).thenReturn(VERSION);
        when(versions.nextDisplayNo(VERSION)).thenReturn(1);
        EvalCase stored = EvalCase.builder().id(7).universeId(UNIVERSE).versionId(VERSION).displayNo(1).build();
        when(versions.requireWritableCases(anyCollection())).thenReturn(List.of(stored));
        doAnswer(inv -> {
            isolationAtLock.add(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
            steps.add("lock");
            return null;
        }).when(versions).lockForDisplayNo(anyLong());

        EvalCaseRepository repository = mock(EvalCaseRepository.class);
        when(repository.findIdsByVersionId(VERSION)).thenAnswer(inv -> {
            steps.add("readQuestions");
            return List.of();
        });
        when(repository.saveAll(anyList())).thenAnswer(inv -> {
            List<EvalCase> rows = inv.getArgument(0);
            rows.forEach(r -> r.setId(100));
            return rows;
        });
        UniverseService universes = mock(UniverseService.class);
        when(universes.nameOf(UNIVERSE)).thenReturn("u1");

        EvalCrudService target = new EvalCrudService(repository, mock(EvalCaseToolLimitRepository.class),
                mock(TextStoreService.class), mock(ExpressionEvalCaseLabelLoader.class), universes,
                mock(SettingService.class), versions, mock(EvalProfileService.class), null, null);
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new NoDatabase(), new AnnotationTransactionAttributeSource()));
        service = (EvalCrudService) proxy.getProxy();
    }

    @Test
    void everyEntryThatNumbersHoldsTheLockInAReadCommittedTransaction() {
        service.addEvalCases(request("q1"));
        service.addEvalCases(request("q2"), PromotionBasis.AUTHORED);
        service.importEvalCases(request("q3"), true);
        service.deleteEvalCases(Set.of(7));

        assertThat(isolationAtLock).hasSize(4).containsOnly(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Test
    void registrationReadsTheQuestionsAlreadyThereAfterTheLock() {
        service.addEvalCases(request("q1"));

        assertThat(steps).containsExactly("lock", "readQuestions");
    }

    private static AddEvalCasesRequest request(String question) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql("SELECT 1");
        return new AddEvalCasesRequest(UNIVERSE, VERSION, List.of(c));
    }

    /** 트랜잭션의 속성만 세우고 DB 는 열지 않는다. */
    private static final class NoDatabase extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
