package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 같은 질문을 덮어쓰며 새 케이스도 더하는 파일 반입은 Universe 행 락을 첫 쓰기보다 먼저 잡는다. 덮어쓴 행의 락을
 * 쥔 채 Universe 락을 기다리면, Universe 락을 쥐고 그 version 의 행을 고치는 삭제의 재배치와 서로를 기다려 데드락이다.
 *
 * Rule: TI-C3
 */
class ImportOverwriteTakesTheUniverseLockFirstTest {

    private static final Long UNIVERSE = 3L;
    private static final Long VERSION = 50L;
    private static final int EXISTING = 7;

    @Test
    void theUniverseLockComesBeforeTheOverwrittenRowIsWritten() {
        EvalCaseVersionService versions = mock(EvalCaseVersionService.class);
        when(versions.requireWritableVersion(VERSION, UNIVERSE)).thenReturn(VERSION);
        when(versions.requireWritableCase(EXISTING)).thenReturn(
                EvalCase.builder().id(EXISTING).universeId(UNIVERSE).versionId(VERSION).displayNo(1).build());
        when(versions.nextDisplayNo(VERSION)).thenReturn(2);
        UniverseService universes = mock(UniverseService.class);
        when(universes.nameOf(UNIVERSE)).thenReturn("u1");
        EvalCaseRepository repository = mock(EvalCaseRepository.class);
        when(repository.findIdsByVersionId(VERSION)).thenReturn(List.of(EXISTING));
        when(repository.saveAll(anyList())).thenAnswer(inv -> {
            List<EvalCase> rows = inv.getArgument(0);
            rows.forEach(r -> r.setId(100));
            return rows;
        });
        TextStoreService texts = mock(TextStoreService.class);
        when(texts.readBatch(any(), anyList(), any())).thenReturn(Map.of(String.valueOf(EXISTING), "q"));
        EvalCrudService service = new EvalCrudService(repository, mock(EvalCaseToolLimitRepository.class), texts,
                mock(ExpressionEvalCaseLabelLoader.class), universes, mock(SettingService.class), versions,
                mock(EvalProfileService.class), null, null);

        AddEvalCasesResponse response = service.importEvalCases(
                new AddEvalCasesRequest(UNIVERSE, VERSION, List.of(caseOf("q"), caseOf("new"))), true);

        assertThat(response.getUpdatedCount()).isEqualTo(1);
        assertThat(response.getAddedCount()).isEqualTo(1);

        InOrder order = inOrder(versions, repository);
        order.verify(versions).lockForDisplayNo(UNIVERSE);
        order.verify(repository, atLeastOnce()).save(argThat(row -> Integer.valueOf(EXISTING).equals(row.getId())));
    }

    private static EvalCaseRequest caseOf(String question) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql("SELECT 1");
        return c;
    }
}
