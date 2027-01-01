package com.daquv.quvi.service.workflow;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.util.JsonMappers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Trace 본문을 가릴 값 집합은 turn 이 끝나며 남긴 것에 그치지 않는다. 아직 남기지 않은 turn(도는 중·
 *          남기기 전에 죽음)과 남긴 뒤 다시 돈 turn(되물음 재개)도 node 체크포인트·turn 끝 체크포인트와 이 인스턴스의 진행 중
 *          기록으로 가리고, 그 어디서든 무엇을 가렸는지 모르면 본문을 내지 않는다(null). turn 끝 체크포인트는 Node 가 아니라
 *          turn 의 기록이어도 같은 값 집합에 든다 — 빠지면 그 값이 Trace 본문에 원문으로 선다.
 *
 * Rule: DM-O1, TR-I23
 */
class TraceBodyMaskValuesTest {

    private static final String WF = "wf";
    private static final String NAME = "홍길동";
    private static final String SSN = "9001011234567";

    private TextStoreService textStoreService;
    private NodeRepository nodeRepository;
    private MaskedValueRegistry registry;
    private TurnRecords turnRecords;
    private WorkflowTraceReader reader;

    @BeforeEach
    void setUp() {
        textStoreService = mock(TextStoreService.class);
        nodeRepository = mock(NodeRepository.class);
        registry = new MaskedValueRegistry();
        // 키 없는 cipher 는 평문 passthrough
        StoredValueCipher cipher = new StoredValueCipher(SecretCipher.disabled());
        turnRecords = new TurnRecords(textStoreService, cipher);
        reader = new WorkflowTraceReader(nodeRepository, textStoreService, cipher, registry,
                mock(GenerationRepository.class), turnRecords);
        when(nodeRepository.findIdsByWorkflowId(WF)).thenReturn(List.of("n1", "n2"));
    }

    private void checkpoint(String nodeId, String json) {
        when(textStoreService.read(TextStoreEntityType.NODE, nodeId, WorkflowTraceReader.NODE_STATE_FIELD))
                .thenReturn(json);
    }

    @Test
    void aTurnThatHasNotLeftItsValuesIsMaskedFromItsCheckpoints() {
        checkpoint("n1", "{\"maskedValues\":{\"" + SSN + "\":\"***\"},\"userMaskedValues\":{}}");
        checkpoint("n2", "{\"maskedValues\":{\"" + SSN + "\":\"***\"},\"userMaskedValues\":{\"" + NAME + "\":\"홍**\"}}");

        assertThat(reader.maskValuesForDisplay(WF, false)).containsKeys(SSN, NAME);
        assertThat(reader.maskValuesForDisplay(WF, true)).containsKey(SSN).doesNotContainKey(NAME);
    }

    @Test
    void theTurnEndCheckpointMasksTheTurnsBodiesAndItsOwnDisplay() {
        String field = TurnRecords.field(TurnRecords.Kind.FINAL_STATE, LocalDateTime.of(2026, 12, 1, 9, 0));
        String state = "{\"maskedValues\":{},\"userMaskedValues\":{\"" + NAME + "\":\"홍**\"},\"inputQuestion\":\"" + NAME + "\"}";
        when(textStoreService.readByFieldPrefix(TextStoreEntityType.WORKFLOW, WF, TurnRecords.Kind.FINAL_STATE.prefix()))
                .thenReturn(Map.of(field, state));
        when(textStoreService.read(TextStoreEntityType.WORKFLOW, WF, field)).thenReturn(state);

        assertThat(reader.maskValuesForDisplay(WF, false)).containsKey(NAME);
        assertThat(reader.recordForDisplay(WF, field, false)).doesNotContain("\"inputQuestion\":\"" + NAME);
    }

    @Test
    void aResumedTurnAddsWhatItSawAfterTheValuesWereLeft() throws Exception {
        when(textStoreService.read(TextStoreEntityType.WORKFLOW, WF, WorkflowTraceReader.MASK_VALUES_FIELD))
                .thenReturn(JsonMappers.DEFAULT.writeValueAsString(
                        new WorkflowTraceReader.MaskValues(Map.of(SSN, "***"), Map.of(), false, Map.of())));
        checkpoint("n2", "{\"maskedValues\":{},\"userMaskedValues\":{\"" + NAME + "\":\"홍**\"}}");

        assertThat(reader.maskValuesForDisplay(WF, false)).containsKeys(SSN, NAME);
    }

    @Test
    void aTurnRunningOnThisInstanceAddsItsLiveValues() {
        registry.forUsers().restore(WF, true, Map.of(NAME, "홍**"));

        assertThat(reader.maskValuesForDisplay(WF, false)).containsKey(NAME);
        assertThat(reader.maskValuesForDisplay(WF, true)).doesNotContainKey(NAME);
    }

    @Test
    void unknownAnywhereWithholdsTheBodies() {
        checkpoint("n1", "{\"maskedValues\":{},\"maskRestoreFailed\":true}");
        assertThat(reader.maskValuesForDisplay(WF, false)).isNull();

        checkpoint("n1", "{\"maskedValues\":{}}");
        registry.restore(WF, true, null);
        assertThat(reader.maskValuesForDisplay(WF, false)).isNull();
    }

    @Test
    void aCheckpointThatCannotBeOpenedWithholdsTheBodies() {
        checkpoint("n1", WorkflowTraceReader.UNREADABLE);

        assertThat(reader.maskValuesForDisplay(WF, false)).isNull();
    }
}
