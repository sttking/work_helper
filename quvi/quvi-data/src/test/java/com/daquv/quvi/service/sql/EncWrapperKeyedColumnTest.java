package com.daquv.quvi.service.sql;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 암호화 표시를 거치지 않고 SQL 을 짓는 자리가 묻는 "이 물리 컬럼에 키가 걸렸나" 는 암호화 키나 복호화 키
 * 어느 하나만 걸려도 그렇다고 답하고, 같은 이름의 model 끼리 갈려 정할 수 없어도 그렇다고 답한다(모르면 걸린 것으로 본다).
 *
 * Rule: PX-IENC3
 */
class EncWrapperKeyedColumnTest {

    @Test
    void aColumnWithEitherKeyOrAnUndecidedKeyIsKeyed() {
        Map<String, Object> manifest = Map.of("semantic_tables", List.of(
                model("accounts", element("acct", "PA", null), element("owner", null, "PD"), element("branch", null, null)),
                model("ledger", element("memo", "PM", null)),
                model("ledger", element("memo", null, null))));

        assertThat(EncWrapper.isKeyed(manifest, "ACCOUNTS", "Acct")).isTrue();
        assertThat(EncWrapper.isKeyed(manifest, "accounts", "owner")).isTrue();
        assertThat(EncWrapper.isKeyed(manifest, "accounts", "branch")).isFalse();
        assertThat(EncWrapper.isKeyed(manifest, "ledger", "memo")).isTrue();
        assertThat(EncWrapper.isKeyed(null, "accounts", "acct")).isFalse();
    }

    private static Map<String, Object> model(String table, Map<?, ?>... elements) {
        return Map.of("name", table, "node_relation", Map.of("alias", table), "columns", List.of(elements));
    }

    private static Map<String, Object> element(String column, String encKey, String decKey) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("column", column);
        if (encKey != null) e.put("enc_key", encKey);
        if (decKey != null) e.put("dec_key", decKey);
        return e;
    }
}
