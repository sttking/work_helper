package com.daquv.quvi.service.workflow;

import java.util.Map;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.util.JsonMappers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 운영자 trace 에 나가는 node state 는 그 turn 이 가린 값을 열람자의 역할에 맞게 치환한
 * 것이고, 재개가 되읽는 node state 는 원본 그대로다. 무엇을 가려야 하는지 모르는 turn 의 node state 는
 * 사람에게 통째로 내지 않는다.
 *
 * Rule: DM-A1, DM-C3, DM-O12
 */
class NodeStateDisplayMaskingTest {

    private static final String NAME = "홍길동";
    private static final String SSN = "9001011234567";
    private static final String STATE = "{\"toolHistory\":[{\"toolResponse\":\"" + NAME + " / " + SSN + "\"}]}";

    private TextStoreService textStoreService;
    private WorkflowTraceReader reader;

    @BeforeEach
    void setUp() {
        textStoreService = mock(TextStoreService.class);
        // 키 없는 cipher 는 평문 passthrough — 여기서 보는 것은 봉투가 아니라 치환이다.
        reader = new WorkflowTraceReader(mock(NodeRepository.class), textStoreService,
                new StoredValueCipher(SecretCipher.disabled()), new MaskedValueRegistry(), mock(GenerationRepository.class), mock(TurnRecords.class));
        when(textStoreService.read(TextStoreEntityType.NODE, "n1", WorkflowTraceReader.NODE_STATE_FIELD))
                .thenReturn(STATE);
    }

    private void turnLeft(WorkflowTraceReader.MaskValues values) throws Exception {
        when(textStoreService.read(TextStoreEntityType.WORKFLOW, "wf", WorkflowTraceReader.MASK_VALUES_FIELD))
                .thenReturn(JsonMappers.DEFAULT.writeValueAsString(values));
    }

    @Test
    void eachViewerSeesTheirOwnMaskedState_andResumeStillReadsTheOriginal() throws Exception {
        turnLeft(new WorkflowTraceReader.MaskValues(Map.of(SSN, "***"), Map.of(SSN, "***", NAME, "***"), false, Map.of()));

        assertThat(reader.nodeStateForDisplay("wf", "n1", true)).contains(NAME).doesNotContain(SSN);
        assertThat(reader.nodeStateForDisplay("wf", "n1", false)).doesNotContain(NAME).doesNotContain(SSN);
        assertThat(reader.nodeState("n1")).isEqualTo(STATE);
    }

    /** turn 이 값 집합을 남기기 전에 죽었으면 node state 가 체크포인트로 들고 있는 것으로 가린다. */
    @Test
    void aTurnThatDiedBeforeLeavingItsValuesIsMaskedFromTheCheckpointInsideTheState() {
        when(textStoreService.read(TextStoreEntityType.NODE, "n1", WorkflowTraceReader.NODE_STATE_FIELD))
                .thenReturn("{\"maskedValues\":{\"" + SSN + "\":\"***\"},\"answer\":\"" + SSN + "\"}");

        assertThat(reader.nodeStateForDisplay("wf", "n1", true)).doesNotContain(SSN);
    }

    @Test
    void aTurnWhoseMaskRecordWasLostShowsNoStateAtAll() throws Exception {
        turnLeft(new WorkflowTraceReader.MaskValues(Map.of(), Map.of(), true, Map.of()));

        assertThat(reader.nodeStateForDisplay("wf", "n1", true))
                .isEqualTo(SensitiveMasker.RESTORE_FAILED_MARKER);
    }

    @Test
    void aTurnWhoseMaskRecordCannotBeDecryptedShowsTheUndecryptableWordingNotTheRestoreFailure() throws Exception {
        StoredValueCipher oldKey = new StoredValueCipher(SecretCipher.withKey(new byte[32]));
        byte[] other = new byte[32];
        other[0] = 1;
        reader = new WorkflowTraceReader(mock(NodeRepository.class), textStoreService,
                new StoredValueCipher(SecretCipher.withKey(other)), new MaskedValueRegistry(), mock(GenerationRepository.class), mock(TurnRecords.class));
        when(textStoreService.read(TextStoreEntityType.WORKFLOW, "wf", WorkflowTraceReader.MASK_VALUES_FIELD))
                .thenReturn(oldKey.seal(JsonMappers.DEFAULT.writeValueAsString(
                        new WorkflowTraceReader.MaskValues(Map.of(SSN, "***"), Map.of(), false, Map.of()))));

        assertThat(reader.nodeStateForDisplay("wf", "n1", true)).isEqualTo(WorkflowTraceReader.UNREADABLE);
    }
}
