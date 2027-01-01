package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * invariant — a second factor whose status this version does not know counts as on: the password alone signs nobody in, and
 * no new factor takes its place.
 *
 * Rule: DL-I23
 */
@SpringBootTest
class SecondFactorOfANewerVersionTest {

    @Autowired
    private SecondFactors secondFactors;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void anUnknownStatusIsOnAndIsNotReplaced() {
        String user = "later-" + System.nanoTime();
        jdbc.update("INSERT INTO quvi_user_second_factor (user_id, factor_type, secret_enc, status, last_step, created_at)"
                + " VALUES (?, 'TOTP', 'x', 'LATER', 0, CURRENT_TIMESTAMP)", user);

        assertThat(secondFactors.requirementFor(new Account(user, user, Set.of(), List.of(), null, List.of(), Map.of()))).isEqualTo(SecondFactors.Requirement.VERIFY);
        assertThatThrownBy(() -> secondFactors.verify(user, "000000")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> secondFactors.beginEnrollment(user)).isInstanceOf(AuthRejected.class);
    }
}
