package com.daquv.quvi.service.nl2sql;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.migration.boot.Nl2sqlResultOwnedColumnsMigration;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.workflow.TurnAccess;
import com.daquv.quvi.service.workflow.TurnUniverseResolver;
import com.daquv.quvi.util.JsonMappers;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 원본 예외를 받은 열람자의 답변을 열 수 없으면(키가 바뀌어 복호화 실패) 그 열람자 역할의 기본 판정으로
 * 가린 답변본이 나간다. 운영자 답변본에는 Hide from users 값이 원본으로 남아 있어, 역할을 가리지 않고 그것을 내면 customer
 * 역할에게 샌다.
 *
 * Rule: DM-O13
 */
class UnreadableOriginalAnswerFallsBackToTheRoleDefaultTest {

    private static final String WORKFLOW_ID = "wf-unreadable-original";
    private static final String NAME = "홍길동";
    private static final String ANSWER = NAME + " 님의 부서는 영업 입니다.";
    private static final String FOR_OPERATORS = ANSWER;
    private static final String FOR_USERS = "*** 님의 부서는 영업 입니다.";

    private static SecretCipher cipherWithKey(String key) {
        return new SecretCipher(Base64.getEncoder().encodeToString(key.getBytes(StandardCharsets.UTF_8)), false);
    }

    private static Nl2sqlResultStorageService storageHoldingAnAnswerSealedUnderALostKey() {
        String sealed = new StoredValueCipher(cipherWithKey("quvi-test-lost-key-32-bytes!!!!!")).seal(ANSWER);
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(TextStoreEntityType.NL2SQL_RESULT, WORKFLOW_ID, "finalAnswer")).thenReturn(sealed);
        when(textStore.exists(TextStoreEntityType.NL2SQL_RESULT, WORKFLOW_ID, "finalAnswerDisplayOperators"))
                .thenReturn(true);
        when(textStore.read(TextStoreEntityType.NL2SQL_RESULT, WORKFLOW_ID, "finalAnswerDisplayOperators"))
                .thenReturn(FOR_OPERATORS);
        when(textStore.exists(TextStoreEntityType.NL2SQL_RESULT, WORKFLOW_ID, "finalAnswerDisplayUsers"))
                .thenReturn(true);
        when(textStore.read(TextStoreEntityType.NL2SQL_RESULT, WORKFLOW_ID, "finalAnswerDisplayUsers"))
                .thenReturn(FOR_USERS);
        StoredValueCipher current = new StoredValueCipher(cipherWithKey("quvi-test-at-rest-key-32bytes!!!"));
        return new Nl2sqlResultStorageService(mock(Nl2sqlResultRepository.class), textStore,
                mock(TextStoreRepository.class), mock(Nl2sqlResultRowStore.class), JsonMappers.DEFAULT,
                new MaskedValueRegistry(), current, mock(TurnUniverseResolver.class), mock(TurnAccess.class), mock(Nl2sqlResultOwnedColumnsMigration.class));
    }

    @Test
    void aCustomerRoleGetsTheCustomerCopyWhenTheOriginalCannotBeOpened() {
        assertThat(storageHoldingAnAnswerSealedUnderALostKey().readOriginalAnswer(WORKFLOW_ID, false))
                .isEqualTo(FOR_USERS)
                .doesNotContain(NAME);
    }

    @Test
    void anOperatorRoleGetsTheOperatorCopyWhenTheOriginalCannotBeOpened() {
        assertThat(storageHoldingAnAnswerSealedUnderALostKey().readOriginalAnswer(WORKFLOW_ID, true))
                .isEqualTo(FOR_OPERATORS);
    }
}
