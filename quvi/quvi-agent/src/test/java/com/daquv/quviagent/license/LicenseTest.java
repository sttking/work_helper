package com.daquv.quviagent.license;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.LocalDate;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — control-plane 의 발급 도구가 만든 License 문자열을 그대로 읽는다(base64url padding 없음, 압축 UTF-8
 *          JSON, 서명 메시지 {@code quvi-license:v1:} + payload). 서명 밖에서 고친 payload, 다른 키의 서명, 접두 없이 같은 키로
 *          서명한 메시지(V3 API Key 서명과 같은 꼴), 모르는 버전은 받지 않는다.
 *
 *          <p>픽스처는 발급 도구의 Python 코드와 버린 키로 한 번 만든 것이다 — Java 로 다시 만들면 두 언어가 같은 인코딩을 쓰는지
 *          아무것도 재지 않는다.
 *
 * Rule: DEP-D23
 */
class LicenseTest {

    private static PublicKey issuerKey;
    private static KeyPair otherKey;

    @BeforeAll
    static void keys() throws Exception {
        issuerKey = KeyFactory.getInstance("ML-DSA").generatePublic(new X509EncodedKeySpec(
                Base64.getDecoder().decode(fixture("test-mldsa65.pub"))));
        otherKey = KeyPairGenerator.getInstance("ML-DSA-65").generateKeyPair();
    }

    @Test
    void readsWhatTheIssuerSigned() throws IOException {
        License license = License.read(fixture("acme-2027-12-31.license"), issuerKey);

        assertThat(license.id()).isEqualTo("3f0c2b9e-6d1a-4c55-9a43-0d2f7b1e8c11");
        assertThat(license.deployment()).isEqualTo("Acme 본사 운영");
        assertThat(license.expires()).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(license.issued()).isEqualTo("2026-12-17T03:00:00+00:00");
        assertThat(license.note()).isEqualTo("PoC 연장분 — 2027 계약");
    }

    @Test
    void theNoteIsOptional() throws IOException {
        assertThat(License.read(fixture("acme-no-note.license"), issuerKey).note()).isNull();
    }

    @Test
    void aPayloadEditedOutsideTheSignatureIsRefused() throws IOException {
        String[] parts = fixture("acme-2027-12-31.license").split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
                .replace("2027-12-31", "2099-12-31");
        String edited = parts[0] + "." + b64url(payload.getBytes(StandardCharsets.UTF_8)) + "." + parts[2];

        assertThatThrownBy(() -> License.read(edited, issuerKey)).hasMessageContaining("서명");
    }

    @Test
    void anotherKeysSignatureIsRefused() throws Exception {
        byte[] payload = payloadOf(fixture("acme-2027-12-31.license"));
        String forged = "QVL1." + b64url(payload) + "." + b64url(sign(otherKey, "quvi-license:v1:", payload));

        assertThatThrownBy(() -> License.read(forged, issuerKey)).hasMessageContaining("서명");
        assertThat(License.read(forged, otherKey.getPublic()).deployment()).isEqualTo("Acme 본사 운영");
    }

    @Test
    void aSignatureWithoutTheLicensePrefixIsRefused() throws Exception {
        byte[] payload = payloadOf(fixture("acme-2027-12-31.license"));
        String unprefixed = "QVL1." + b64url(payload) + "." + b64url(sign(otherKey, "", payload));

        assertThatThrownBy(() -> License.read(unprefixed, otherKey.getPublic())).hasMessageContaining("서명");
    }

    @Test
    void anUnknownVersionIsRefusedEvenWhenSigned() throws IOException {
        assertThatThrownBy(() -> License.read(fixture("acme-v2.license"), issuerKey)).hasMessageContaining("v=2");
    }

    @Test
    void anythingButThreeQvl1PartsIsRefused() {
        assertThatThrownBy(() -> License.read("QVL2.a.b", issuerKey)).hasMessageContaining("형식");
        assertThatThrownBy(() -> License.read("QVL1.a", issuerKey)).hasMessageContaining("형식");
        assertThatThrownBy(() -> License.read("QVL1.a.b.c", issuerKey)).hasMessageContaining("형식");
    }

    @Test
    void theShippedPublicKeyLoadsAndIsNotTheFixtureKey() throws IOException {
        PublicKey shipped = License.supplierKey();

        assertThatThrownBy(() -> License.read(fixture("acme-2027-12-31.license"), shipped)).hasMessageContaining("서명");
    }

    static String fixture(String name) throws IOException {
        return new ClassPathResource("license/" + name).getContentAsString(StandardCharsets.UTF_8).strip();
    }

    private static byte[] payloadOf(String license) {
        return Base64.getUrlDecoder().decode(license.split("\\.")[1]);
    }

    private static byte[] sign(KeyPair key, String prefix, byte[] payload) throws Exception {
        Signature signer = Signature.getInstance("ML-DSA");
        signer.initSign(key.getPrivate());
        signer.update(prefix.getBytes(StandardCharsets.UTF_8));
        signer.update(payload);
        return signer.sign();
    }

    private static String b64url(byte[] raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }
}
