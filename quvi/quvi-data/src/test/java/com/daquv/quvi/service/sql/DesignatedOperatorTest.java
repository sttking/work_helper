package com.daquv.quvi.service.sql;

import com.daquv.quvi.fixture.AccountRows;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;

/**
 * Purpose: invariant — Operator 는 지금 들어올 수 있는 계정일 때만 유효하다: 회수됐거나 만료 시각이 지난 계정은 행이 남아
 * 있어도 무효이고, 그 실행은 멈출 사유를 받는다.
 *
 * Rule: CM-I12
 */
class DesignatedOperatorTest {

    private final UserRepository users = mock(UserRepository.class);
    private final DesignatedOperator designatedOperator = new DesignatedOperator(users);

    private User stored(String userId) {
        User user = User.builder().userId(userId).userNm(userId).build();
        when(users.findLive(userId)).thenReturn(Optional.of(user));
        return user;
    }

    @Test
    @DisplayName("회수·만료되지 않은 계정의 Operator 는 유효하다")
    void usableAccountIsValid() {
        AccountRows.expireAt(stored("user1"), LocalDateTime.now().plusDays(1));

        assertThat(designatedOperator.rejectionFor("user1")).isNull();
    }

    @Test
    @DisplayName("회수된 계정은 행이 남아 있어도 Operator 로 무효다")
    void revokedAccountIsNotValid() {
        AccountRows.revokeAt(stored("user1"), LocalDateTime.now().minusMinutes(1));

        assertThat(designatedOperator.rejectionFor("user1")).contains("유효하지 않아");
        assertThat(designatedOperator.isValid("user1")).isFalse();
    }

    @Test
    @DisplayName("만료 시각이 지난 계정은 행이 남아 있어도 Operator 로 무효다")
    void expiredAccountIsNotValid() {
        AccountRows.expireAt(stored("user1"), LocalDateTime.now().minusMinutes(1));

        assertThat(designatedOperator.rejectionFor("user1")).contains("유효하지 않아");
        assertThat(designatedOperator.isValid("user1")).isFalse();
    }

    @Test
    @DisplayName("없어진 계정은 Operator 로 무효다")
    void missingAccountIsNotValid() {
        when(users.findLive("user1")).thenReturn(Optional.empty());

        assertThat(designatedOperator.rejectionFor("user1")).contains("유효하지 않아");
    }
}
