package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.migration.boot.Nl2sqlResultOwnedColumnsMigration;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 키가 바뀌어 복호화할 수 없는 결과 행은 오류가 아니고, 빈 행("기록이 없다" 로 읽힌다)도 아니다.
 * 그 행은 전 컬럼이 "복호화 불가" 문구인 행으로 읽히고, 읽을 수 있는 이웃 행은 그대로 읽힌다.
 *
 * Rule: DM-C3
 */
class Nl2sqlResultUnreadableRowTest {

    private static final String WORKFLOW_ID = "wf-unreadable-row";

    @Test
    void rowSealedWithAnotherKeyReadsAsUnreadableMarkerInEveryColumn() {
        String foreign = sealedWithAnotherKey("[\"a\",1]");
        Nl2sqlResultStorageService service = serviceReading(List.of("[\"x\",2]", foreign, ""));

        SqlResult read = service.readStoredRows(WORKFLOW_ID, 0, 0, 10);

        assertThat(read.rows()).hasSize(3);
        assertThat(read.rows().get(0)).containsExactly("x", 2);
        assertThat(read.rows().get(1))
                .containsExactly(WorkflowTraceReader.UNREADABLE, WorkflowTraceReader.UNREADABLE);
        assertThat(read.rows().get(2)).isEmpty();
    }

    private static Nl2sqlResultStorageService serviceReading(List<String> storedRows) {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(eq(TextStoreEntityType.NL2SQL_RESULT), anyString(), eq("exec:0:columns")))
                .thenReturn("[{\"name\":\"tag\",\"type\":\"VARCHAR\"},{\"name\":\"n\",\"type\":\"INTEGER\"}]");
        Nl2sqlResultRowStore rowStore = mock(Nl2sqlResultRowStore.class);
        when(rowStore.read(eq(WORKFLOW_ID), eq(0), anyInt(), anyInt())).thenReturn(storedRows);
        return new Nl2sqlResultStorageService(
                mock(Nl2sqlResultRepository.class), textStore, mock(TextStoreRepository.class), rowStore,
                new ObjectMapper(), new MaskedValueRegistry(), new StoredValueCipher(SecretCipher.disabled()),
                mock(TurnUniverseResolver.class), mock(TurnAccess.class), mock(Nl2sqlResultOwnedColumnsMigration.class));
    }

    private static String sealedWithAnotherKey(String plaintext) {
        SecretCipher otherKeyCipher = new SecretCipher(Base64.getEncoder().encodeToString(
                "ANOTHER-32byte-key-ANOTHER-32byt".getBytes(StandardCharsets.UTF_8)), false);
        return otherKeyCipher.encrypt(plaintext);
    }
}
