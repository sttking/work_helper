package com.daquv.quvi.service.eval;

import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — display_no 를 쓰는 삭제는 Universe 행 락을 첫 걸음으로 잡고, 그 뒤에 행을 지운다. 행 락을 쥔 채 Universe 락을
 * 기다리면 같은 version 의 두 삭제가 서로를 기다려 데드락이다. 여러 Universe 면 universeId 오름차순이다.
 *
 * Rule: TI-C3
 */
class DeleteTakesTheUniverseLockFirstTest {

    @Test
    void theUniverseLocksComeFirstInAscendingOrder_thenTheRowsAreDeleted() {
        EvalCaseVersionService versions = mock(EvalCaseVersionService.class);
        EvalCase inHigher = row(1, 50L, 9L);
        EvalCase inLower = row(2, 60L, 3L);
        when(versions.requireWritableCases(anyCollection())).thenReturn(List.of(inHigher, inLower));
        EvalCaseRepository repository = mock(EvalCaseRepository.class);
        EvalCrudService service = new EvalCrudService(repository, mock(EvalCaseToolLimitRepository.class),
                mock(TextStoreService.class), mock(ExpressionEvalCaseLabelLoader.class), mock(UniverseService.class), mock(SettingService.class), versions,
                null, null, null);

        service.deleteEvalCases(Set.of(1, 2));

        InOrder order = inOrder(versions);
        order.verify(versions).lockForDisplayNo(3L);
        order.verify(versions).lockForDisplayNo(9L);
        order.verify(versions).purgeRows(anyCollection());
        order.verify(versions).deleteRows(anyCollection());
    }

    private static EvalCase row(int id, Long versionId, Long universeId) {
        EvalCase t = mock(EvalCase.class);
        when(t.getId()).thenReturn(id);
        when(t.getVersionId()).thenReturn(versionId);
        when(t.getUniverseId()).thenReturn(universeId);
        return t;
    }
}
