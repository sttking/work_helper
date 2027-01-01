package com.daquv.quvi.service.atrest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/**
 * Purpose: 마스터 키 교체가 한 번에 다 바꾸는 날이 아니라 다시 저장될 때마다 옮겨 가는 일이 된다.
 * 정량 invariant: (1) 봉투는 {@code QVS2:} 이고 봉인한 키의 id 를 담는다, (2) 옛 키(previous)의 QVS2·QVS1 값은 새 키
 * 배포에서도 읽힌다, (3) reseal 은 지금 키가 아닌 봉투를 지금 키로 옮기고, 열 수 없는 봉투는 그대로 둔다,
 * (4) 키 id 에 맞는 키가 없으면 fail-loud 이고 그 id 를 말한다, (5) 지금 키 없이 옛 키만 주면 기동을 거부한다.
 *
 * Rule: SEC-I6
 */
class SecretCipherKeyRotationTest {

    private static final byte[] OLD = "OLD-key-OLD-key-OLD-key-OLD-key!".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEW = "NEW-key-NEW-key-NEW-key-NEW-key!".getBytes(StandardCharsets.UTF_8);

    private static String b64(byte[] raw) {
        return Base64.getEncoder().encodeToString(raw);
    }

    /** keyId 가 없던 앞선 봉투 — {@code QVS1:} + base64(IV||ct||tag). */
    private static String qvs1(byte[] raw, String plain) throws Exception {
        byte[] iv = new byte[12];
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(raw, "AES"), new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, out, 0, iv.length);
        System.arraycopy(ct, 0, out, iv.length, ct.length);
        return SecretCipher.MARKER_V1 + b64(out);
    }

    @Test
    void 봉투는_QVS2_이고_같은_키의_봉투만_지금_키로_본다() {
        SecretCipher newCipher = SecretCipher.withKey(NEW);
        String sealed = newCipher.encrypt("pw");

        assertThat(sealed).startsWith("QVS2:");
        assertThat(SecretCipher.isMarked(sealed)).isTrue();
        assertThat(newCipher.isCurrent(sealed)).isTrue();
        assertThat(SecretCipher.withKey(OLD).isCurrent(sealed)).isFalse();
        assertThat(SecretCipher.MARKER).hasSameSizeAs(SecretCipher.MARKER_V1);
    }

    @Test
    void 옛_키의_QVS2_와_QVS1_은_새_키_배포에서도_읽힌다() throws Exception {
        String oldV2 = SecretCipher.withKey(OLD).encrypt("pw-v2");
        String oldV1 = qvs1(OLD, "pw-v1");
        SecretCipher rotating = new SecretCipher(b64(NEW), false, b64(OLD));

        assertThat(rotating.decrypt(oldV2)).isEqualTo("pw-v2");
        assertThat(rotating.decrypt(oldV1)).isEqualTo("pw-v1");
        assertThat(rotating.isCurrent(oldV2)).isFalse();
    }

    @Test
    void reseal_은_지금_키가_아닌_봉투를_지금_키로_옮긴다() throws Exception {
        SecretCipher rotating = SecretCipher.withKeys(NEW, OLD);
        String oldV2 = SecretCipher.withKey(OLD).encrypt("pw");
        String oldV1 = qvs1(OLD, "pw");

        for (String old : new String[] {oldV2, oldV1}) {
            String moved = rotating.reseal(old);
            assertThat(rotating.isCurrent(moved)).isTrue();
            assertThat(SecretCipher.withKey(NEW).decrypt(moved)).isEqualTo("pw");
        }
        String current = rotating.encrypt("pw");
        assertThat(rotating.reseal(current)).isSameAs(current);
    }

    @Test
    void reseal_은_열_수_없는_봉투를_그대로_둔다() {
        String lost = SecretCipher.withKey(OLD).encrypt("pw");

        assertThat(SecretCipher.withKey(NEW).reseal(lost)).isEqualTo(lost);
    }

    @Test
    void 키_id_에_맞는_키가_없으면_fail_loud_이고_그_id_를_말한다() {
        String lost = SecretCipher.withKey(OLD).encrypt("pw");
        String lostId = java.util.HexFormat.of().formatHex(Base64.getDecoder().decode(lost.substring(5)), 0, 4);

        assertThatThrownBy(() -> SecretCipher.withKey(NEW).decrypt(lost))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(lostId)
                .hasMessageContaining("QUVI_AT_REST_PREVIOUS_KEYS");
    }

    @Test
    void 지금_키_없이_옛_키만_주면_기동을_거부한다() {
        assertThatThrownBy(() -> new SecretCipher("", false, b64(OLD)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("QUVI_AT_REST_KEY");
    }

    @Test
    void 옛_키는_각각_32바이트여야_한다() {
        assertThatThrownBy(() -> new SecretCipher(b64(NEW), false, b64(OLD) + "," + b64(new byte[16])))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at-rest-previous-keys");
    }
}
