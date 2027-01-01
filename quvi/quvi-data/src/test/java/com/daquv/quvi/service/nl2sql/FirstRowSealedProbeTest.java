package com.daquv.quvi.service.nl2sql;

import java.util.List;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.repository.Nl2sqlResultRowRepository;
import com.daquv.quvi.service.atrest.SecretCipher;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — 항목이 at-rest 암호화됐는지는 결과 행 저장소의 맨 앞 행 첫 조각만 보고 가른다. 그 쿼리가 실제
 * DB 에서 항목 단위로, 행 번호가 0 이 아니어도, 한 행이 여러 조각이어도 같은 답을 낸다.
 *
 * Rule: DM-O6
 */
class FirstRowSealedProbeTest extends BaseIntegrationTest {

    private static final String ENVELOPE = SecretCipher.MARKER + "AAAA";

    @Autowired private Nl2sqlResultRowStore rowStore;
    @Autowired private Nl2sqlResultRowRepository rowRepository;

    @Test
    void aFirstRowStartingWithTheEnvelopeMarkerIsSealedEvenWhenItSpansSeveralChunks() {
        String wide = ENVELOPE + "A".repeat(9000);   // 4000 byte 조각 셋
        rowStore.insert("wf-probe-wide", 0, 0, List.of(wide, "[\"plain\"]"));

        assertThat(rowStore.startsSealed("wf-probe-wide", 0)).isTrue();
        assertThat(rowRepository.findFirstRowHead("wf-probe-wide", 0, SecretCipher.MARKER.length()))
                .as("넓은 행도 첫 조각의 앞 부분만 읽는다")
                .containsExactly(SecretCipher.MARKER);
    }

    @Test
    void aFirstRowWithoutTheMarkerIsNotSealedEvenIfALaterRowIs() {
        rowStore.insert("wf-probe-plain", 0, 0, List.of("[\"a\"]", ENVELOPE));

        assertThat(rowStore.startsSealed("wf-probe-plain", 0)).isFalse();
    }

    @Test
    void theVerdictIsPerItemAndFollowsTheLowestRowNumber() {
        rowStore.insert("wf-probe-items", 0, 0, List.of("[\"a\"]"));
        rowStore.insert("wf-probe-items", 1, 5, List.of(ENVELOPE, "[\"b\"]"));

        assertThat(rowStore.startsSealed("wf-probe-items", 0)).as("앞 항목은 평문이다").isFalse();
        assertThat(rowStore.startsSealed("wf-probe-items", 1)).as("행 번호가 5 에서 시작해도 맨 앞 행을 본다").isTrue();
    }

    @Test
    void anItemWithoutRowsIsNotSealed() {
        assertThat(rowStore.startsSealed("wf-probe-none", 0)).isFalse();
    }
}
