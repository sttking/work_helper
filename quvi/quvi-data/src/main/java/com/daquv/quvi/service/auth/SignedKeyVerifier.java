package com.daquv.quvi.service.auth;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.EdECPoint;
import java.security.spec.EdECPublicKeySpec;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.NamedParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.math.BigInteger;
import java.util.Base64;

/**
 * API Key 서명 검증기 — 키 포맷이 서명 알고리즘을 정한다.
 *
 * <p>V2: {@code {uuid}.{exp}.{installationId}.{sig}}, Ed25519, 서명 페이로드 {@code v2:{uuid}:{exp}:{installationId}}.
 * exp 는 epoch seconds (0 = 무기한). {@code installationId} 세그먼트는 포맷·서명 하위호환을 위해 페이로드에 남지만
 * 검증에는 쓰이지 않는다 (설치 바인딩은 검증 측이 대조 양변을 모두 통제하는 on-prem 에서 강제 불가라 폐기 — 신규 키는 빈 값).
 * <br>V3: {@code {uuid}.{exp}.v3.{alg}.{sig}}, 서명 페이로드 {@code v3:{alg}:{uuid}:{exp}}. alg 는 {@code mldsa65} 하나이고
 * exp 는 0 일 수 없다(무기한 키를 더 내지 않는다). alg 를 페이로드에 넣어 한 알고리즘의 서명을 다른 알고리즘으로 읽히게 하지 못한다.
 *
 * <p>계약: ML-DSA 는 JDK 17.0.21 이상에만 있다. 그보다 낮은 JDK 이거나 ML-DSA 공개키가 배포물에 없으면 V3 키는 모두 거부된다.
 * V2 를 받지 않도록 설정했는데 V3 를 검증할 수 없으면 기동을 거부한다 — 어느 키도 통과할 수 없는 배포가 조용히 뜨지 않게.
 */
@Slf4j
@Component
public class SignedKeyVerifier {

    private static final String PUBLIC_KEY_PATH = "keys/daquv-signing.pub";
    private static final String ML_DSA_65_PUBLIC_KEY_PATH = "keys/daquv-signing-mldsa65.pub";
    static final String V3 = "v3";
    static final String ML_DSA_65 = "mldsa65";

    private PublicKey publicKey;
    // null 이면 V3 키는 통과할 수 없다.
    private PublicKey mlDsa65PublicKey;

    private final Clock clock;
    private final boolean acceptEd25519;

    @Autowired
    public SignedKeyVerifier(@Value("${quvi.security.api-key.accept-ed25519:true}") String acceptEd25519) {
        // boolean 으로 바인딩하면 Spring 이 0·no·off 도 false 로 읽는다 — 거부로 돌리는 값은 false 하나만 받는다.
        this(Clock.systemUTC(), !"false".equalsIgnoreCase(acceptEd25519 == null ? "" : acceptEd25519.trim()));
    }

    SignedKeyVerifier(Clock clock) {
        this(clock, true);
    }

    SignedKeyVerifier(Clock clock, boolean acceptEd25519) {
        this.clock = clock;
        this.acceptEd25519 = acceptEd25519;
    }

    /**
     * Ed25519 공개키 로드 실패는 deploy artifact 결손이거나 키 포맷 손상이다. silent fallback(publicKey=null)으로
     * 두면 모든 API Key가 무음으로 401 거부되어 "키가 잘못됐나" 디버깅으로 운영자가 헤맨다.
     * fail-fast로 Spring context 기동을 막아 즉시 표면화시킨다.
     */
    @PostConstruct
    void init() {
        try {
            String b64 = readResource(PUBLIC_KEY_PATH);
            byte[] rawBytes = Base64.getDecoder().decode(b64);

            // Ed25519 raw 32-byte public key → Java PublicKey
            // 최상위 비트가 부호, 나머지가 y 좌표
            boolean xOdd = (rawBytes[rawBytes.length - 1] & 0x80) != 0;
            byte[] yBytes = rawBytes.clone();
            yBytes[yBytes.length - 1] &= 0x7F; // 부호 비트 제거
            // little-endian → big-endian
            reverse(yBytes);
            BigInteger y = new BigInteger(1, yBytes);

            EdECPublicKeySpec spec = new EdECPublicKeySpec(
                    NamedParameterSpec.ED25519, new EdECPoint(xOdd, y));
            publicKey = KeyFactory.getInstance("EdDSA").generatePublic(spec);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Failed to load signing public key from " + PUBLIC_KEY_PATH
                            + ". API key authentication cannot be initialized.", e);
        }
        log.debug("Signed key verifier initialized (Ed25519 public key loaded)");

        mlDsa65PublicKey = loadMlDsa65PublicKey();
        requireSomeKeyCanPass();
    }

    private static PublicKey loadMlDsa65PublicKey() {
        ClassPathResource resource = new ClassPathResource(ML_DSA_65_PUBLIC_KEY_PATH);
        if (!resource.exists()) {
            log.info("ML-DSA-65 서명 공개키가 배포물에 없다 — V3 API Key 는 통과하지 못한다.");
            return null;
        }
        byte[] der;
        try {
            der = Base64.getDecoder().decode(readResource(ML_DSA_65_PUBLIC_KEY_PATH));
        } catch (Exception e) {
            // 파일이 있는데 읽지 못하면 배포물 손상이다 — Ed25519 공개키와 같이 기동에서 드러낸다.
            throw new IllegalStateException("Failed to read " + ML_DSA_65_PUBLIC_KEY_PATH, e);
        }
        try {
            PublicKey key = KeyFactory.getInstance("ML-DSA").generatePublic(new X509EncodedKeySpec(der));
            log.debug("Signed key verifier: ML-DSA-65 public key loaded");
            return key;
        } catch (NoSuchAlgorithmException e) {
            log.warn("이 JDK({}) 에는 ML-DSA 가 없다 — V3 API Key 는 통과하지 못한다. JDK 17.0.21 이상이 필요하다.",
                    System.getProperty("java.version"));
            return null;
        } catch (InvalidKeySpecException e) {
            throw new IllegalStateException("Invalid ML-DSA-65 public key in " + ML_DSA_65_PUBLIC_KEY_PATH, e);
        }
    }

    void requireSomeKeyCanPass() {
        if (acceptEd25519) {
            log.info("API Key 검증: Ed25519(V2) 받음, ML-DSA-65(V3) {}", mlDsa65PublicKey != null ? "받음" : "받지 못함");
            return;
        }
        if (mlDsa65PublicKey == null) {
            throw new IllegalStateException(
                    "quvi.security.api-key.accept-ed25519=false 인데 ML-DSA-65(V3) 키를 검증할 수 없다 — 어느 API Key 도 통과하지"
                            + " 못한다. JDK 17.0.21 이상과 ML-DSA-65 공개키가 든 빌드가 필요하다. 아니면 이 설정을 되돌릴 것.");
        }
        log.info("API Key 검증: ML-DSA-65(V3) 만 받는다 — Ed25519(V2) 키는 거부한다.");
    }

    private static String readResource(String path) throws IOException {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
    }

    /**
     * API Key 문자열의 서명을 검증한다 — <b>모든</b> API key 가 검증 대상이다(종류별 예외 없음).
     *
     * @param apiKeyString 전체 키 문자열 (V2: uuid.exp.installationId.sig). null·형식 불일치는
     *                     예외가 아니라 {@code false} 다.
     */
    public boolean verify(String apiKeyString) {
        return check(apiKeyString) == Result.VALID;
    }

    /**
     * 서명은 맞고 서명된 exp 만 지난 키인가 — {@link #verify} 가 거부한 사유를 로그로 가를 때만 쓴다.
     * 서명이 틀리거나 형식이 다르면 exp 가 과거여도 {@code false} 다(서명 없는 exp 는 믿을 값이 아니다).
     */
    public boolean isExpired(String apiKeyString) {
        return check(apiKeyString) == Result.EXPIRED;
    }

    private enum Result { VALID, EXPIRED, REJECTED }

    private Result check(String apiKeyString) {
        if (apiKeyString == null) {
            return Result.REJECTED;
        }

        String[] parts = apiKeyString.split("\\.");
        if (parts.length == 4) {
            if (!acceptEd25519) {
                log.debug("V2 key rejected: Ed25519 keys are not accepted on this deployment");
                return Result.REJECTED;
            }
            return verifyV2(parts);
        }
        if (parts.length == 5 && V3.equals(parts[2])) {
            return verifyV3(parts);
        }
        log.debug("Signature verification failed: unexpected key format (parts={})", parts.length);
        return Result.REJECTED;
    }

    /** V2: {uuid}.{exp}.{installationId}.{sig} */
    private Result verifyV2(String[] parts) {
        String uuid = parts[0];
        String expStr = parts[1];
        String installationIdInKey = parts[2];
        String sigBase64 = parts[3];

        long exp;
        try {
            exp = Long.parseLong(expStr);
        } catch (NumberFormatException e) {
            log.debug("V2 key rejected: invalid exp");
            return Result.REJECTED;
        }

        byte[] payload = ("v2:" + uuid + ":" + exp + ":" + installationIdInKey)
                .getBytes(StandardCharsets.UTF_8);
        if (!verifySignature("EdDSA", publicKey, payload, sigBase64)) {
            log.debug("V2 key rejected: signature mismatch");
            return Result.REJECTED;
        }

        // 서명 검증 통과 후 만료 체크. installationId 는 검증하지 않는다 (설치 바인딩 폐기 — 서명
        // 페이로드 재계산에만 쓰이고 별도 대조는 없음).
        if (exp != 0 && clock.instant().getEpochSecond() > exp) {
            // 만료는 예상된 업무 조건이다 — keyName 과 함께 한 줄로 남기는 건 호출자(ApiKeyGuard) 몫.
            log.debug("V2 key rejected: expired (exp={})", exp);
            return Result.EXPIRED;
        }

        return Result.VALID;
    }

    /** V3: {uuid}.{exp}.v3.{alg}.{sig} */
    private Result verifyV3(String[] parts) {
        String uuid = parts[0];
        String alg = parts[3];
        if (!ML_DSA_65.equals(alg)) {
            log.debug("V3 key rejected: unknown alg");
            return Result.REJECTED;
        }
        if (mlDsa65PublicKey == null) {
            log.debug("V3 key rejected: ML-DSA-65 cannot be verified on this deployment");
            return Result.REJECTED;
        }
        long exp;
        try {
            exp = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            log.debug("V3 key rejected: invalid exp");
            return Result.REJECTED;
        }
        // 서명보다 먼저 본다 — 무기한 V3 는 발급되지 않으니 서명이 맞을 수 없고, 맞더라도 받지 않는다.
        if (exp <= 0) {
            log.debug("V3 key rejected: no expiry");
            return Result.REJECTED;
        }
        byte[] payload = (V3 + ":" + alg + ":" + uuid + ":" + exp).getBytes(StandardCharsets.UTF_8);
        if (!verifySignature("ML-DSA", mlDsa65PublicKey, payload, parts[4])) {
            log.debug("V3 key rejected: signature mismatch");
            return Result.REJECTED;
        }
        if (clock.instant().getEpochSecond() > exp) {
            log.debug("V3 key rejected: expired (exp={})", exp);
            return Result.EXPIRED;
        }
        return Result.VALID;
    }

    private static boolean verifySignature(String algorithm, PublicKey key, byte[] payload, String sigBase64) {
        try {
            // base64url 패딩 복원
            String padded = sigBase64;
            int mod = padded.length() % 4;
            if (mod > 0) padded += "=".repeat(4 - mod);
            byte[] signature = Base64.getUrlDecoder().decode(padded);

            Signature verifier = Signature.getInstance(algorithm);
            verifier.initVerify(key);
            verifier.update(payload);
            return verifier.verify(signature);
        } catch (Exception e) {
            log.debug("Signature verification error: {}", e.toString());
            return false;
        }
    }

    private static void reverse(byte[] arr) {
        for (int i = 0, j = arr.length - 1; i < j; i++, j--) {
            byte tmp = arr[i];
            arr[i] = arr[j];
            arr[j] = tmp;
        }
    }
}
