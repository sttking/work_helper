package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.EncWrapper;

/**
 * Purpose: invariant — 암호화 표시가 쓰는 키는 셰이퍼가 지금 보는 manifest 의 키다. 같은 manifest 인 동안은 키 맵을 다시
 * 만들지 않고, 로더가 새 manifest 를 돌려주면 다음 물음부터 그 manifest 의 키를 쓴다(옛 키가 남으면 새로 암호화한 컬럼의
 * 평문 조건이 그대로 나간다).
 */
class AccessShaperEncryptionKeysTest {

    @Test
    void keysAreBuiltOncePerManifestAndFollowANewManifest() {
        Map<String, Object> plain = manifest(Map.of("column", "acct"));
        AtomicReference<Map<String, Object>> current = new AtomicReference<>(plain);
        AccessShaper shaper = new AccessShaper(new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return current.get();
            }
        }, "postgres");

        EncWrapper.Keys first = shaper.encryptionKeys(null);
        assertThat(shaper.encryptionKeys(null)).isSameAs(first);
        assertThat(shaper.keysColumn("accounts", "acct", null)).isFalse();

        current.set(manifest(Map.of("column", "acct", "enc_key", "PA")));

        assertThat(shaper.keysColumn("accounts", "acct", null)).isTrue();
        assertThat(EncWrapper.wrap("SELECT * FROM accounts WHERE acct = '110'", "postgres", shaper.encryptionKeys(null))
                .sql()).isEqualTo("SELECT * FROM accounts WHERE acct = '{{enc.PA:110}}'");
    }

    private static Map<String, Object> manifest(Map<String, Object> element) {
        return Map.of("semantic_tables", List.of(Map.of(
                "name", "accounts", "node_relation", Map.of("alias", "accounts"), "columns", List.of(element))));
    }
}
