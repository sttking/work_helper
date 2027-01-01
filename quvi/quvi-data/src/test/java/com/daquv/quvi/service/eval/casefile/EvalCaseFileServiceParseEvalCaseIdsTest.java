package com.daquv.quvi.service.eval.casefile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — {@code evalCaseIds=2147483647-2147483647} 은 구간 길이 검사(1건)를 통과한 뒤 int 루프 변수가 넘쳐
 * 끝나지 않고 메모리를 소진했다. 정수 범위 끝의 구간도 유한하게 끝나야 한다.
 */
class EvalCaseFileServiceParseEvalCaseIdsTest {

    @Test
    @Timeout(5)
    void rangeEndingAtIntMax_terminates() {
        assertThat(EvalCaseFileService.parseEvalCaseIds("2147483647-2147483647")).containsExactly(Integer.MAX_VALUE);
        assertThat(EvalCaseFileService.parseEvalCaseIds("2147483645-2147483647"))
                .isEqualTo(Set.of(Integer.MAX_VALUE - 2, Integer.MAX_VALUE - 1, Integer.MAX_VALUE));
    }
}
