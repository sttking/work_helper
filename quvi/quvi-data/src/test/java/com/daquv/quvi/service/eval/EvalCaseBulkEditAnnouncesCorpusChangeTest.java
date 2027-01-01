package com.daquv.quvi.service.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.retrieval.ExpressionCorpusChanged;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;

/**
 * Purpose: invariant — Eval Case 를 한꺼번에 바꾸는 경로(diff 적용, import)가 label cache 만 비우고 끝나면 retriever
 * 색인이 옛 Gold corpus 로 남는다. 그래서 그 경로는 corpus 변경도 알린다.
 */
class EvalCaseBulkEditAnnouncesCorpusChangeTest {

    @Test
    void invalidatingAfterABulkEditAnnouncesTheCorpusChangeOfThatVersion() {
        List<Object> published = new ArrayList<>();
        EvalCaseVersionService service = new EvalCaseVersionService(
                mock(EvalCaseRepository.class), mock(EvalCaseToolLimitRepository.class),
                mock(EvalRunResultRepository.class), mock(LayerVersionRepository.class),
                mock(UniverseRepository.class), mock(TextStoreService.class), mock(VersionWriteGuard.class),
                mock(ExpressionEvalCaseLabelLoader.class), published::add);

        service.invalidateCachesAfterCommit(42L);

        assertThat(published).containsExactly(new ExpressionCorpusChanged(42L));
    }
}
