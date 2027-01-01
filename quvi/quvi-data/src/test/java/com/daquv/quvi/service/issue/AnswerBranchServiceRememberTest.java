package com.daquv.quvi.service.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import com.daquv.quvi.repository.AnswerBranchPointerRepository;

/**
 * Purpose: incident — 2026-11-28 같은 사람의 첫 답을 두 instance 가 함께 기억하면 늦은 쪽의 INSERT 가 기본키에 걸려
 * 이미 기록된 답이 실패로 끝났다. 늦은 쪽은 예외 없이 자기 Branch 로 다시 쓴다.
 */
class AnswerBranchServiceRememberTest {

    @Test
    void theLateWriterOfAFirstPointerOverwritesInsteadOfFailing() {
        Map<String, Long> rows = new HashMap<>();
        AnswerBranchPointerRepository repository = mock(AnswerBranchPointerRepository.class);
        // 늦은 쪽이 UPDATE 를 볼 때는 행이 없었고, INSERT 직전에 다른 instance 가 먼저 넣었다.
        when(repository.point(anyLong(), anyString(), anyLong())).thenAnswer(inv -> {
            String key = inv.getArgument(0) + ":" + inv.getArgument(1);
            if (rows.containsKey(key)) {
                rows.put(key, inv.getArgument(2));
                return 1;
            }
            return 0;
        });
        when(repository.insert(anyLong(), anyString(), any())).thenAnswer(inv -> {
            rows.put(inv.getArgument(0) + ":" + inv.getArgument(1), 501L);
            throw new DataIntegrityViolationException("duplicate key");
        });
        AnswerBranchService service = new AnswerBranchService(null, repository, null, null, null);

        assertThatCode(() -> service.remember(7L, "user1", 502L)).doesNotThrowAnyException();

        assertThat(rows).containsEntry("7:user1", 502L);
    }
}
