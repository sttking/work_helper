package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.atrest.AtRestCipher;

/**
 * invariant — after the at-rest key is rotated, every stored second-factor secret, active or still being enrolled, is
 * sealed again under the new key at startup, so dropping the previous key does not lock anyone out.
 */
@SpringBootTest(properties = {
        "quvi.agent.at-rest-key=cm90YXRlZC1hdC1yZXN0LWtleS1mb3ItdGVzdC0zMmI=",
        "quvi.agent.at-rest-previous-keys=dGVzdC1vbmx5LWF0LXJlc3Qta2V5LTMyLWJ5dGVzISE="})
class SecondFactorsResealTest {

    private static final String PREVIOUS_KEY = "dGVzdC1vbmx5LWF0LXJlc3Qta2V5LTMyLWJ5dGVzISE=";

    @Autowired
    private SecondFactors secondFactors;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AtRestCipher cipher;

    @Test
    void secretsSealedUnderThePreviousKeyMoveToTheNewKeyAndStillOpen() {
        AtRestCipher previous = AtRestCipher.withKey(Base64.getDecoder().decode(PREVIOUS_KEY));
        jdbc.update("DELETE FROM quvi_user_second_factor");
        factor("ada", "ACTIVE", 7, previous.seal("ACTIVE-SECRET"));
        factor("bo", "PENDING", 0, previous.seal("PENDING-SECRET"));
        factor("cy", "ACTIVE", 3, cipher.seal("CURRENT-SECRET"));
        assertThat(cipher.isCurrent(previous.seal("x"))).isFalse();

        assertThat(secondFactors.resealAll()).isEqualTo(2);

        Map<String, String> secrets = new HashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT user_id, secret_enc FROM quvi_user_second_factor")) {
            secrets.put((String) row.get("user_id"), (String) row.get("secret_enc"));
        }
        assertThat(secrets.values()).allMatch(cipher::isCurrent);
        assertThat(List.of(cipher.open(secrets.get("ada")), cipher.open(secrets.get("bo")),
                cipher.open(secrets.get("cy")))).containsExactly("ACTIVE-SECRET", "PENDING-SECRET", "CURRENT-SECRET");
        assertThat(jdbc.queryForObject("SELECT last_step FROM quvi_user_second_factor WHERE user_id = 'ada'",
                Long.class)).as("the step already accepted is not given back").isEqualTo(7L);
        assertThat(secondFactors.resealAll()).as("nothing is left to move").isZero();
    }

    private void factor(String userId, String status, long step, String sealed) {
        jdbc.update("INSERT INTO quvi_user_second_factor (user_id, factor_type, secret_enc, status, last_step,"
                + " created_at) VALUES (?, 'TOTP', ?, ?, ?, CURRENT_TIMESTAMP)", userId, sealed, status, step);
    }
}
