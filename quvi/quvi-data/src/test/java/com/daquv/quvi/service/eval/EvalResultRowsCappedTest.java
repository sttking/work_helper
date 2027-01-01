package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — eval 결과 기록에 남는 gold·pred 행은 화면 cap 까지다. 그래도 미리보기의 꼬리와 전체 행
 *          수는 전량에서 온다 — 남긴 행에서 다시 만들면 꼬리가 cap 경계의 행이 되고 전체 행 수가 cap 이 된다.
 *
 * Rule: TI-I6, TI-I6b
 */
class EvalResultRowsCappedTest extends BaseIntegrationTest {

    // app.eval.detail-max-rows 기본값
    private static final int CAP = 200;
    private static final int TOTAL = 250;

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunService evalRunService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void persistedRowsStopAtTheCapButThePreviewTailComesFromEveryRow() throws Exception {
        SqlResult pred = rows(TOTAL);
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .goldSql("SELECT n FROM t").predSql("SELECT n FROM t")
                .goldResult(rows(3)).predResult(pred)
                .build();

        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, newRun(), 1, "전체 목록", r);

        JsonNode stored = objectMapper.readTree(textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT,
                String.valueOf(saved.getId()), EvalRunService.FIELD_PRED_RESULT));
        assertThat(stored.get("rows")).hasSize(CAP);

        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());
        assertThat(dto.getPredResultPreview().getTotalRows()).isEqualTo(TOTAL);
        assertThat(firstValues(dto.getPredResultPreview().getTail())).containsExactly(245, 246, 247, 248, 249);
        assertThat(firstValues(dto.getPredResultPreview().getHead())).containsExactly(0, 1, 2, 3, 4);
        // 작은 결과는 그대로다
        assertThat(dto.getGoldResultPreview().getTotalRows()).isEqualTo(3);
    }

    private static SqlResult rows(int count) {
        List<Object[]> rows = new ArrayList<>();
        for (int n = 0; n < count; n++) {
            rows.add(new Object[]{n});
        }
        return new SqlResult(List.of(new ColumnHeader("n", ColumnType.INTEGER)), rows);
    }

    private static List<Integer> firstValues(List<Object[]> rows) {
        List<Integer> out = new ArrayList<>();
        for (Object[] row : rows) {
            out.add(((Number) row[0]).intValue());
        }
        return out;
    }

    private Long newRun() {
        return evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .label("rows-capped-test")
                .universeId(1L)
                .totalCount(0).passCount(0).failCount(0)
                .status(EvalRunStatus.RUNNING)
                .build()).getId();
    }
}
