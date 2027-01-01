package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.DomainTuningSummary;
import com.daquv.quvi.service.sl.retrieval.RetrievalAutoTuner.TuningResult;

/**
 * Purpose: invariant — 승인된 Proposal 은 반영 시점에 version 의 상태를 다시 판정받는다. 그 version 이 ACTIVE main 이
 *          아니면(Branch 이거나, job 이 시작한 뒤 main 이 내려갔다면) weight override 는 한 건도 쓰이지 않는다.
 *
 * Rule: SLR-C13, SV-I15
 */
class RetrievalAutoTunerApplyGateTest {

    private static final long VERSION_ID = 42L;

    private RetrievalConfigService configService;
    private VersionWriteGuard guard;
    private RetrievalAutoTuner tuner;

    @BeforeEach
    void setUp() {
        configService = mock(RetrievalConfigService.class);
        guard = mock(VersionWriteGuard.class);
        tuner = new RetrievalAutoTuner(mock(GoldCaseLoader.class), configService, mock(SettingService.class),
                mock(RetrievalSimulator.class), guard, mock(JoinAdjacencyIndexLoader.class));
    }

    private static TuningResult resultWithChanges() {
        DomainTuningSummary expression = new DomainTuningSummary(
                RetrievalDomain.EXPRESSION.value(), 0.4, 0.6, 4, 6, 10, 30,
                Map.of(RetrievalConfigKeys.WEIGHT_BM25, 1.75), List.of(), null, 0.5, 0.7, 3, List.of(), 0.02, null, null);
        return new TuningResult(expression, DomainTuningSummary.empty(RetrievalDomain.TABLE.value(), 10), 12, 100L);
    }

    @Test
    void aVersionThatRefusesTheGateReceivesNoOverride() {
        doThrow(new BusinessException(ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE))
                .when(guard).rejectUnlessActiveMain(VERSION_ID);

        assertThatThrownBy(() -> tuner.applyProposal(VERSION_ID, resultWithChanges()))
                .isInstanceOf(BusinessException.class);

        verifyNoInteractions(configService);
    }

    @Test
    void anAdmittedVersionReceivesTheChangedKeys() {
        tuner.applyProposal(VERSION_ID, resultWithChanges());

        verify(configService).set(VERSION_ID, RetrievalDomain.EXPRESSION, RetrievalConfigKeys.WEIGHT_BM25, 1.75);
    }
}
