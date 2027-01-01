package com.daquv.quvi.service.workflow;

import java.util.List;
import java.util.Map;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.util.JsonMappers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 운영자에게 Trace 밖(알림 등)으로 내는 글은 Hide on screens 값까지 가리고, Trace 는 Hide from everyone
 *          값만 가린다. 운영자 화면용 값 집합을 모르는 turn(되살리지 못했거나 그 집합을 남기기 전의 기록)이면 Trace 밖으로는
 *          글을 내지 않는다(null).
 *
 * Rule: DM-O2
 */
class ScreenMaskValuesTest {

    private static final String WF = "wf";
    private static final String SSN = "9001011234567";    // Hide from everyone
    private static final String PHONE = "01012345678";    // Hide on screens
    private static final String NAME = "홍길동";           // Hide from users

    private TextStoreService textStoreService;
    private NodeRepository nodeRepository;
    private MaskedValueRegistry registry;
    private WorkflowTraceReader reader;

    @BeforeEach
    void setUp() {
        textStoreService = mock(TextStoreService.class);
        nodeRepository = mock(NodeRepository.class);
        registry = new MaskedValueRegistry();
        // 키 없는 cipher 는 평문 passthrough
        StoredValueCipher cipher = new StoredValueCipher(SecretCipher.disabled());
        reader = new WorkflowTraceReader(nodeRepository, textStoreService, cipher, registry,
                mock(GenerationRepository.class), new TurnRecords(textStoreService, cipher));
        when(nodeRepository.findIdsByWorkflowId(WF)).thenReturn(List.of("n1"));
    }

    private void turnLeft(WorkflowTraceReader.MaskValues values) throws Exception {
        when(textStoreService.read(TextStoreEntityType.WORKFLOW, WF, WorkflowTraceReader.MASK_VALUES_FIELD))
                .thenReturn(JsonMappers.DEFAULT.writeValueAsString(values));
    }

    private void checkpoint(String json) {
        when(textStoreService.read(TextStoreEntityType.NODE, "n1", WorkflowTraceReader.NODE_STATE_FIELD)).thenReturn(json);
    }

    @Test
    void anOperatorOutsideTraceGetsHideOnScreensValuesMaskedToo() throws Exception {
        turnLeft(new WorkflowTraceReader.MaskValues(Map.of(SSN, "***"),
                Map.of(SSN, "***", PHONE, "***", NAME, "***"), false, Map.of(SSN, "***", PHONE, "***")));

        assertThat(reader.maskValuesForScreen(WF, true)).containsKeys(SSN, PHONE).doesNotContainKey(NAME);
        assertThat(reader.maskValuesForDisplay(WF, true)).containsKey(SSN).doesNotContainKeys(PHONE, NAME);
        assertThat(reader.maskValuesForScreen(WF, false)).containsKeys(SSN, PHONE, NAME);
    }

    @Test
    void aTurnThatHasNotLeftItsValuesIsMaskedFromItsCheckpointAndLiveRecord() {
        checkpoint("{\"maskedValues\":{},\"operatorMaskedValues\":{\"" + PHONE + "\":\"***\"}}");
        registry.forOperators().restore(WF, true, Map.of(SSN, "***"));

        assertThat(reader.maskValuesForScreen(WF, true)).containsKeys(SSN, PHONE);
        assertThat(reader.maskValuesForDisplay(WF, true)).doesNotContainKeys(SSN, PHONE);
    }

    @Test
    void aTurnWhoseOperatorScreenValuesAreUnknownWithholdsOutsideTraceOnly() throws Exception {
        // operatorScreens 칸이 생기기 전에 남긴 기록, 또는 운영자 화면용 기록을 되살리지 못한 turn
        turnLeft(new WorkflowTraceReader.MaskValues(Map.of(SSN, "***"), Map.of(SSN, "***", PHONE, "***"), false, null));

        assertThat(reader.maskValuesForScreen(WF, true)).isNull();
        assertThat(reader.maskValuesForDisplay(WF, true)).containsKey(SSN);
        assertThat(reader.maskValuesForScreen(WF, false)).containsKeys(SSN, PHONE);
    }

    @Test
    void aLiveOperatorScreenRecordThatFailedToRestoreWithholds() {
        registry.forOperators().restore(WF, true, null);

        assertThat(reader.maskValuesForScreen(WF, true)).isNull();
        assertThat(reader.maskValuesForDisplay(WF, true)).isNotNull();
    }
}
