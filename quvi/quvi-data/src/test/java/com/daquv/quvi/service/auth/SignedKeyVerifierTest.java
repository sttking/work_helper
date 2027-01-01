package com.daquv.quvi.service.auth;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — `SignedKeyVerifier` Ed25519 서명 검증의 보안 invariant
 *          (API Key 발급 경로 제한 + signing private key 는 Daquv 단독 소유 +
 *          API key channel 검증 contract).
 *            V2 (UUID.exp.installationId.sig):
 *              valid → pass / no-exp → pass / expired → fail
 *              / 만료 경계: exp 그 초까지 pass, exp+1 초부터 fail (고정 Clock 으로 결정적으로)
 *              / exp 변조 (서명 외 변조) → fail / 위조 서명 → fail
 *              / installationId 는 검증하지 않음 — 값이 달라도 pass, 빈 값도 pass (설치 바인딩 폐기)
 *            거부 사유: 서명이 맞고 exp 만 지난 키만 만료다 — 서명이 틀리면 exp 가 과거여도 만료가 아니다
 *            format: 알 수 없는 포맷 (plain UUID, 임의 3-segment, 폐기된 2-part V1) → fail
 *            V3 (UUID.exp.v3.mldsa65.sig, ML-DSA-65):
 *              valid → pass / expired → 만료 / exp 변조·위조 서명·모르는 alg → fail
 *              / 무기한(exp=0) 은 서명이 맞아도 fail / ML-DSA 공개키가 없으면 fail
 *            Ed25519 거부 설정: V2 는 서명이 맞아도 fail, V3 는 pass.
 *              V3 를 검증할 수 없는 배포에서 그 설정을 켜면 기동 거부
 *
 *          Real Ed25519 KeyPair 로 sign↔verify roundtrip 을 거치므로 알고리즘 호환 차이
 *          (provider 변경, Java version 업그레이드 시 crypto API 동작) 도 함께 잡힌다.
 *
 *          <p>classpath 의 실제 공개키 (keys/daquv-signing.pub) 를 쓰지 않고,
 *          테스트용 키쌍을 생성해 PublicKey 필드를 직접 주입.
 *
 * Rule: AR-A1, AR-C17, AR-I4
 */
class SignedKeyVerifierTest {

    private SignedKeyVerifier verifier;
    private PrivateKey testPrivateKey;
    private KeyPair keyPair;
    private static KeyPair mlDsaKeyPair;
    private static final String INSTALLATION_ID = "test-install";
    private static final Instant NOW = Instant.parse("2026-06-15T00:00:00Z");

    @BeforeAll
    static void mlDsaKeys() throws Exception {
        // ML-DSA 키 생성은 Ed25519 보다 무거워 클래스에 한 쌍만 만든다.
        mlDsaKeyPair = KeyPairGenerator.getInstance("ML-DSA-65").generateKeyPair();
    }

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
        KeyPair kp = kpg.generateKeyPair();
        keyPair = kp;
        testPrivateKey = kp.getPrivate();

        verifier = verifierAt(NOW, kp);
    }

    // ---------- V2 ----------

    @Test
    void v2_valid_key_passes() throws Exception {
        String uuid = UUID.randomUUID().toString();
        long exp = NOW.getEpochSecond() + 3600;
        String key = buildV2Key(uuid, exp, INSTALLATION_ID);

        assertThat(verifier.verify(key)).isTrue();
        assertThat(verifier.isExpired(key)).isFalse();
    }

    @Test
    void v2_no_expiry_passes() throws Exception {
        String uuid = UUID.randomUUID().toString();
        String key = buildV2Key(uuid, 0L, INSTALLATION_ID);

        assertThat(verifier.verify(key)).isTrue();
    }

    @Test
    void v2_expired_rejected() throws Exception {
        String uuid = UUID.randomUUID().toString();
        long exp = NOW.getEpochSecond() - 10;
        String key = buildV2Key(uuid, exp, INSTALLATION_ID);

        assertThat(verifier.verify(key)).isFalse();
        assertThat(verifier.isExpired(key)).isTrue();
    }

    @Test
    void v2_key_is_valid_through_its_exp_second_and_expired_one_second_later() throws Exception {
        // 만료는 "exp 가 지났다" 이다 — exp 그 초까지는 유효, exp+1 초부터 만료. 비교를 > 에서 >= 로 바꾸면 여기서 깨진다.
        long exp = NOW.getEpochSecond();
        String key = buildV2Key(UUID.randomUUID().toString(), exp, INSTALLATION_ID);

        SignedKeyVerifier atExp = verifierAt(Instant.ofEpochSecond(exp), keyPair);
        assertThat(atExp.verify(key)).isTrue();
        assertThat(atExp.isExpired(key)).isFalse();

        SignedKeyVerifier oneSecondAfter = verifierAt(Instant.ofEpochSecond(exp + 1), keyPair);
        assertThat(oneSecondAfter.verify(key)).isFalse();
        assertThat(oneSecondAfter.isExpired(key)).isTrue();
    }

    @Test
    void v2_installation_id_not_enforced() throws Exception {
        // 설치 바인딩 폐기: 키에 어떤 installationId 가 박혀 있든 검증에 영향 없음
        // (과거 발급된 non-empty installationId 키의 하위호환).
        String uuid = UUID.randomUUID().toString();
        long exp = NOW.getEpochSecond() + 3600;
        String key = buildV2Key(uuid, exp, "any-other-install");

        assertThat(verifier.verify(key)).isTrue();
    }

    @Test
    void v2_tampered_exp_rejected() throws Exception {
        // 원래 exp=100 으로 서명한 뒤, 키 문자열의 exp만 미래로 바꾼다.
        String uuid = UUID.randomUUID().toString();
        long realExp = 100L;
        String realKey = buildV2Key(uuid, realExp, INSTALLATION_ID);
        String[] parts = realKey.split("\\.");
        long futureExp = NOW.getEpochSecond() + 3600;
        String tamperedKey = parts[0] + "." + futureExp + "." + parts[2] + "." + parts[3];

        assertThat(verifier.verify(tamperedKey)).isFalse();
        assertThat(verifier.isExpired(tamperedKey)).isFalse();
    }

    @Test
    void v2_forged_signature_with_past_exp_is_not_expired() {
        // 서명이 틀린 키는 exp 가 과거여도 만료가 아니라 서명 불일치다 — 서명 없는 exp 는 믿을 값이 아니다.
        String uuid = UUID.randomUUID().toString();
        long exp = NOW.getEpochSecond() - 10;
        String forged = uuid + "." + exp + "." + INSTALLATION_ID + ".AAAAAAAA";

        assertThat(verifier.verify(forged)).isFalse();
        assertThat(verifier.isExpired(forged)).isFalse();
    }

    @Test
    void v2_forged_signature_rejected() {
        String uuid = UUID.randomUUID().toString();
        long exp = NOW.getEpochSecond() + 3600;
        String forged = uuid + "." + exp + "." + INSTALLATION_ID + ".AAAAAAAA";

        assertThat(verifier.verify(forged)).isFalse();
    }

    @Test
    void v2_empty_installation_id_passes() throws Exception {
        // 신규 발급 키는 installationId 세그먼트가 빈 값 (sign_api_key.py). 그대로 검증 통과해야 한다.
        String uuid = UUID.randomUUID().toString();
        long exp = NOW.getEpochSecond() + 3600;
        String key = buildV2Key(uuid, exp, "");

        assertThat(verifier.verify(key)).isTrue();
    }

    // ---------- V3 (ML-DSA-65) ----------

    @Test
    void v3_valid_key_passes() throws Exception {
        String key = buildV3Key(UUID.randomUUID().toString(), NOW.getEpochSecond() + 3600);

        assertThat(mlDsaVerifier(true).verify(key)).isTrue();
        // 배포 단위 게이트는 저장된 만료로 센다 — 등록 때 V3 의 서명된 exp 가 그 칸에 들어가야 만료된 V3 가 게이트를 열어 두지 않는다.
        assertThat(ApiKeyToken.expiryOf(key)).isNotNull();
    }

    @Test
    void v3_expired_key_is_expired() throws Exception {
        String key = buildV3Key(UUID.randomUUID().toString(), NOW.getEpochSecond() - 1);
        SignedKeyVerifier v = mlDsaVerifier(true);

        assertThat(v.verify(key)).isFalse();
        assertThat(v.isExpired(key)).isTrue();
    }

    @Test
    void v3_tampered_exp_rejected() throws Exception {
        String[] parts = buildV3Key(UUID.randomUUID().toString(), 100L).split("\\.");
        String tampered = parts[0] + "." + (NOW.getEpochSecond() + 3600) + ".v3.mldsa65." + parts[4];
        SignedKeyVerifier v = mlDsaVerifier(true);

        assertThat(v.verify(tampered)).isFalse();
        assertThat(v.isExpired(tampered)).isFalse();
    }

    @Test
    void v3_forged_signature_rejected() {
        String forged = UUID.randomUUID() + "." + (NOW.getEpochSecond() + 3600) + ".v3.mldsa65.AAAAAAAA";

        assertThat(mlDsaVerifier(true).verify(forged)).isFalse();
    }

    @Test
    void v3_without_expiry_rejected_even_when_signed() throws Exception {
        String key = buildV3Key(UUID.randomUUID().toString(), 0L);

        assertThat(mlDsaVerifier(true).verify(key)).isFalse();
    }

    @Test
    void v3_unknown_alg_rejected() throws Exception {
        String[] parts = buildV3Key(UUID.randomUUID().toString(), NOW.getEpochSecond() + 3600).split("\\.");
        String other = parts[0] + "." + parts[1] + ".v3.mldsa87." + parts[4];

        assertThat(mlDsaVerifier(true).verify(other)).isFalse();
    }

    @Test
    void v3_rejected_when_the_deployment_cannot_verify_ml_dsa() throws Exception {
        // ML-DSA 공개키가 없거나 JDK 가 ML-DSA 를 모르는 배포 — V3 는 서명이 맞아도 통과하지 못한다.
        String key = buildV3Key(UUID.randomUUID().toString(), NOW.getEpochSecond() + 3600);

        assertThat(verifier.verify(key)).isFalse();
    }

    // ---------- Ed25519 거부 설정 ----------

    @Test
    void ed25519_key_rejected_when_the_deployment_stops_accepting_it() throws Exception {
        String v2 = buildV2Key(UUID.randomUUID().toString(), NOW.getEpochSecond() + 3600, "");
        String v3 = buildV3Key(UUID.randomUUID().toString(), NOW.getEpochSecond() + 3600);
        SignedKeyVerifier v = mlDsaVerifier(false);

        assertThat(v.verify(v2)).isFalse();
        assertThat(v.verify(v3)).isTrue();
    }

    @Test
    void startup_refused_when_ed25519_is_off_and_ml_dsa_cannot_be_verified() {
        SignedKeyVerifier v = new SignedKeyVerifier(Clock.fixed(NOW, ZoneOffset.UTC), false);
        ReflectionTestUtils.setField(v, "publicKey", keyPair.getPublic());

        assertThatThrownBy(v::requireSomeKeyCanPass).isInstanceOf(IllegalStateException.class);
        assertThatCode(mlDsaVerifier(false)::requireSomeKeyCanPass).doesNotThrowAnyException();
    }

    @Test
    void the_shipped_ml_dsa_65_public_key_loads_so_ed25519_can_be_turned_off() {
        // classpath 의 실제 keys/daquv-signing-mldsa65.pub — 읽히지 않으면 Ed25519 를 끈 배포는 기동하지 못한다.
        SignedKeyVerifier v = new SignedKeyVerifier(Clock.fixed(NOW, ZoneOffset.UTC), false);

        assertThatCode(v::init).doesNotThrowAnyException();
    }

    // ---------- format ----------

    @Test
    void unknown_format_rejected() {
        assertThat(verifier.verify("just-a-plain-uuid")).isFalse();
        assertThat(verifier.verify("a.b.c")).isFalse();
    }

    @Test
    void legacy_two_part_key_rejected() throws Exception {
        // 폐기된 V1 2-part 키({uuid}.{sig})는 유효 서명이어도 unknown format 으로 거부된다.
        String uuid = UUID.randomUUID().toString();
        String sig = signBase64Url(uuid + ":USER");

        assertThat(verifier.verify(uuid + "." + sig)).isFalse();
    }

    // ---------- helpers ----------

    private static SignedKeyVerifier verifierAt(Instant now, KeyPair kp) {
        SignedKeyVerifier v = new SignedKeyVerifier(Clock.fixed(now, ZoneOffset.UTC));
        ReflectionTestUtils.setField(v, "publicKey", kp.getPublic());
        return v;
    }

    private SignedKeyVerifier mlDsaVerifier(boolean acceptEd25519) {
        SignedKeyVerifier v = new SignedKeyVerifier(Clock.fixed(NOW, ZoneOffset.UTC), acceptEd25519);
        ReflectionTestUtils.setField(v, "publicKey", keyPair.getPublic());
        ReflectionTestUtils.setField(v, "mlDsa65PublicKey", mlDsaKeyPair.getPublic());
        return v;
    }

    private String buildV3Key(String uuid, long exp) throws Exception {
        Signature s = Signature.getInstance("ML-DSA");
        s.initSign(mlDsaKeyPair.getPrivate());
        s.update(("v3:mldsa65:" + uuid + ":" + exp).getBytes(StandardCharsets.UTF_8));
        return uuid + "." + exp + ".v3.mldsa65." + Base64.getUrlEncoder().withoutPadding().encodeToString(s.sign());
    }

    private String buildV2Key(String uuid, long exp, String installationId) throws Exception {
        String payload = "v2:" + uuid + ":" + exp + ":" + installationId;
        String sig = signBase64Url(payload);
        return uuid + "." + exp + "." + installationId + "." + sig;
    }

    private String signBase64Url(String payload) throws Exception {
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(testPrivateKey);
        s.update(payload.getBytes(StandardCharsets.UTF_8));
        byte[] sig = s.sign();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
    }
}
