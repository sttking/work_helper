package com.daquv.quvi.service.eval;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.TurnOutcome;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallRepository;
import com.daquv.quvi.repository.EvalRunResultToolCallStepRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 키가 바뀌어 복호화할 수 없는 Eval 결과의 gold·pred 표와 턴별 결과는 빈칸("기록이 없다" 로
 * 읽힌다)이 아니라 "복호화 불가" 문구로 채점 화면에 선다. 답변 칸이 비어 있는 결과에서도 그렇다. Masking 재료를 못 열면
 * 답·사유도 원문이나 "본문을 저장하지 않았다" 표지가 아니라 "복호화 불가" 로 선다.
 *
 * Rule: DM-C3
 */
class EvalUnreadableResultTest {

    private static final String TABLE = "{\"columns\":[{\"name\":\"name\",\"type\":\"VARCHAR\"}],\"rows\":[[\"a\"]]}";

    @Test
    void goldPredAndTurnResultsSealedWithAnotherKeyShowTheUnreadableMarker() {
        EvalRunResultDto shown = detailOf(Map.of(
                EvalRunService.FIELD_GOLD_RESULT, sealedWithAnotherKey(TABLE),
                EvalRunService.FIELD_PRED_RESULT, sealedWithAnotherKey(TABLE),
                EvalRunService.FIELD_TURN_RESULTS, sealedWithAnotherKey("[{\"turnIndex\":0},{\"turnIndex\":1}]")));

        assertThat(shown.getGoldResult().rows()).singleElement()
                .satisfies(row -> assertThat(row).containsExactly(WorkflowTraceReader.UNREADABLE));
        assertThat(shown.getPredResult().rows()).singleElement()
                .satisfies(row -> assertThat(row).containsExactly(WorkflowTraceReader.UNREADABLE));
        assertThat(shown.getGoldResultPreview().getHead().get(0)).containsExactly(WorkflowTraceReader.UNREADABLE);
        assertThat(shown.getPredResultPreview().getHead().get(0)).containsExactly(WorkflowTraceReader.UNREADABLE);
        assertThat(shown.getFinalAnswer()).isNull();

        TurnOutcome turn0 = shown.getTurnResults().get(0);
        assertThat(shown.getTurnResults()).hasSize(1);
        assertThat(turn0.getError()).isEqualTo(WorkflowTraceReader.UNREADABLE);
        assertThat(turn0.getGoldResultPreview().getHead().get(0)).containsExactly(WorkflowTraceReader.UNREADABLE);
        assertThat(turn0.getPredResultPreview().getHead().get(0)).containsExactly(WorkflowTraceReader.UNREADABLE);
    }

    @Test
    void textsOfAResultWhoseMaskingMaterialIsSealedWithAnotherKeyShowTheUnreadableMarker() {
        EvalRunResultDto shown = detailOf(Map.of(
                EvalRunService.FIELD_MASK_DISPLAY, sealedWithAnotherKey("{\"operators\":null,\"users\":null}"),
                EvalRunService.FIELD_FINAL_ANSWER, sealedWithAnotherKey("user1 고객의 잔액은 1,000원입니다."),
                EvalRunService.FIELD_RESULT_FAIL_REASON, "user1 값이 다릅니다."));

        assertThat(shown.getFinalAnswer()).isEqualTo(WorkflowTraceReader.UNREADABLE);
        assertThat(shown.getResultFailReasonText()).isEqualTo(WorkflowTraceReader.UNREADABLE);
    }

    @Test
    void storedPlaintextStillReadsAsItsOwnTable() {
        EvalRunResultDto shown = detailOf(Map.of(
                EvalRunService.FIELD_GOLD_RESULT, TABLE,
                EvalRunService.FIELD_PRED_RESULT, TABLE));

        assertThat(shown.getGoldResult().rows().get(0)).containsExactly("a");
        assertThat(shown.getPredResult().rows().get(0)).containsExactly("a");
        assertThat(shown.getTurnResults()).isNull();
    }

    private static EvalRunResultDto detailOf(Map<String, String> stored) {
        EvalRunResultRepository results = mock(EvalRunResultRepository.class);
        EvalRunResult row = new EvalRunResult();
        row.setId(42L);
        when(results.findById(42L)).thenReturn(Optional.of(row));
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.readBatchMultiField(eq(TextStoreEntityType.EVAL_RUN_RESULT), any(), any()))
                .thenReturn(Map.of("42", stored));
        EvalRunService service = new EvalRunService(mock(EvalRunRepository.class), results,
                mock(EvalRunResultToolCallRepository.class), mock(EvalRunResultToolCallStepRepository.class),
                textStore, mock(LayerVersionRepository.class), mock(EvalCaseVersionService.class),
                new StoredValueCipher(cipherWithKey("quvi-test-at-rest-key-32bytes!!!")),
                mock(InstanceIdProvider.class), 100);
        return service.getResultDetail(42L);
    }

    private static String sealedWithAnotherKey(String plaintext) {
        return cipherWithKey("ANOTHER-32byte-key-ANOTHER-32byt").encrypt(plaintext);
    }

    private static SecretCipher cipherWithKey(String key) {
        return new SecretCipher(Base64.getEncoder().encodeToString(key.getBytes(StandardCharsets.UTF_8)), false);
    }
}
