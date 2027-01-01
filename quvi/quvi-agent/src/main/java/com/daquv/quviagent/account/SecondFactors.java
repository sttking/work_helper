package com.daquv.quviagent.account;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.atrest.DeploymentSecrets;
import com.daquv.quviagent.atrest.QuviRecoveryCodeKeys;
import com.daquv.quviagent.settings.Branding;

import lombok.extern.slf4j.Slf4j;

/**
 * 2차 인증의 등록·확인 — 비밀번호가 맞은 뒤 무엇을 더 요구하는지 정한다. 켜진 계정은 늘 묻고, 배포가 필수로 정한 역할의 계정은
 * 등록해야 들어온다.
 *
 * <p>계약: 코드를 맞혀 보는 길은 모두 비밀번호와 표가 다른 횟수 제한을 거친다 — 6자리 코드는 제한이 없으면 뚫린다. 받은 TOTP 단계와
 * 쓴 복구 코드는 다시 받지 않는다. 복구 코드 원문은 만들 때 한 번만 돌려주고 저장하지 않는다.
 *
 * <p>불변식: 등록과 복구 코드는 quvi-data 의 표에 quvi-data 와 같은 모양으로 둔다 — 한 사람이 web_quvi 에서 등록한 것으로 quring 에,
 * quring 에서 등록한 것으로 web_quvi 에 들어온다.
 */
@Slf4j
@Service
public class SecondFactors {

    public enum Requirement { NONE, VERIFY, ENROLL }

    /** 통과한 수단 — 로그인 기록의 수단 이름이 된다. */
    public enum Passed { TOTP, RECOVERY_CODE }

    private static final int RECOVERY_CODE_COUNT = 10;
    private static final int RECOVERY_CODE_LENGTH = 10;
    // 헷갈리는 글자(0/O, 1/I)를 뺀 32자 — 손으로 옮겨 적는 코드라서.
    private static final String RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String INVALID = AuthRejected.INVALID_SECOND_FACTOR;

    private final QuringUserSecondFactorRepository factors;
    private final QuringUserRecoveryCodeRepository recoveryCodes;
    private final AtRestCipher cipher;
    private final QuviRecoveryCodeKeys recoveryKeys;
    private final LoginAttemptGuard guard;
    private final Totp totp;
    private final Set<Role> requiredRoles;

    @Autowired
    SecondFactors(QuringUserSecondFactorRepository factors, QuringUserRecoveryCodeRepository recoveryCodes,
                  AtRestCipher cipher, QuviRecoveryCodeKeys recoveryKeys, LoginAttemptGuard guard,
                  @Value("${quvi.agent.login.second-factor.issuer:}") String issuerLabel,
                  Branding branding,
                  @Value("${quvi.agent.login.second-factor.required-roles:}") String requiredRoles) {
        this(factors, recoveryCodes, cipher, recoveryKeys, guard, new Totp(() -> issuerLabel.isBlank() ? branding.name() : issuerLabel,
                Clock.systemUTC()),
                parseRoles(requiredRoles));
    }

    SecondFactors(QuringUserSecondFactorRepository factors, QuringUserRecoveryCodeRepository recoveryCodes,
                  AtRestCipher cipher, QuviRecoveryCodeKeys recoveryKeys, LoginAttemptGuard guard, Totp totp,
                  Set<Role> requiredRoles) {
        this.factors = factors;
        this.recoveryCodes = recoveryCodes;
        this.cipher = cipher;
        this.recoveryKeys = recoveryKeys;
        this.guard = guard.separateCount();
        this.totp = totp;
        this.requiredRoles = requiredRoles;
    }

    // 오타를 조용히 넘기면 필수라고 믿은 역할이 필수가 아니다 — 기동에서 멈춘다.
    static Set<Role> parseRoles(String csv) {
        Set<Role> out = EnumSet.noneOf(Role.class);
        for (String name : csv == null ? new String[0] : csv.split(",")) {
            if (!name.isBlank()) {
                out.add(Role.parse(name).orElseThrow(() -> new IllegalStateException(
                        "quvi.agent.login.second-factor.required-roles has an unknown role: " + name.strip())));
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Requirement requirementFor(Account account) {
        if (on(account.userId())) {
            return Requirement.VERIFY;
        }
        return requiredByRole(account) ? Requirement.ENROLL : Requirement.NONE;
    }

    private boolean requiredByRole(Account account) {
        return Role.expand(account.roles()).stream().anyMatch(requiredRoles::contains);
    }

    // 이 버전이 모르는 상태도 켜진 것으로 센다 — 꺼진 것으로 읽으면 비밀번호만으로 들어오거나 새로 등록해 갈아 끼울 수 있다.
    private boolean on(String userId) {
        return factors.existsByUserIdAndStatusNot(userId, QuringUserSecondFactor.PENDING);
    }

    /** 설정 화면이 보이는 2차 인증의 지금 — 복구 코드는 남은 개수만이다. */
    public record Status(boolean enabled, boolean requiredByPolicy, long recoveryCodesLeft) {
    }

    @Transactional(readOnly = true)
    public Status statusOf(Account account) {
        boolean enabled = on(account.userId());
        return new Status(enabled, requiredByRole(account),
                enabled ? recoveryCodes.countByUserId(account.userId()) : 0);
    }

    /**
     * 본인이 2차 인증을 끈다 — 배포가 필수로 정한 역할의 계정은 끄지 못하고, 지금 코드(또는 복구 코드)를 맞혀야 한다. 복구 코드도
     * 함께 지운다.
     */
    @Transactional
    public void disable(Account account, String code) {
        // 코드보다 먼저 본다 — 끌 수 없는데 맞힌 코드를 써 버리지 않게.
        if (requiredByRole(account)) {
            throw new AuthRejected(AuthRejected.SECOND_FACTOR_REQUIRED, 409,
                    "a role of this account requires a second factor");
        }
        requireCurrentCode(account.userId(), code);
        factors.deleteByUserId(account.userId());
        recoveryCodes.deleteByUserId(account.userId());
    }

    /** 지금 코드(또는 복구 코드)를 맞힌 본인에게 새 복구 코드를 <b>이때 한 번만</b> 돌려준다 — 옛 것은 모두 못 쓴다. */
    @Transactional
    public List<String> regenerateRecoveryCodes(String userId, String code) {
        requireCurrentCode(userId, code);
        return replaceRecoveryCodes(userId);
    }

    // 로그인의 두 번째 단계와 같은 판정·같은 횟수다 — 계정 화면이 코드를 맞혀 보는 옆문이 되지 않게.
    private void requireCurrentCode(String userId, String code) {
        if (!on(userId)) {
            throw new AuthRejected(AuthRejected.SECOND_FACTOR_OFF, 409, "no second factor is on");
        }
        verify(userId, code);
    }

    /** 지금 at-rest 키가 아닌 것으로 봉인된 2차 인증 비밀(켜진 것·등록 중인 것)을 옮긴다 — 키 교체 뒤 기동 때 부른다. */
    @Transactional
    public int resealAll() {
        int moved = 0;
        for (QuringUserSecondFactor f : factors.findAll()) {
            String stored = f.getSecretEnc();
            // 봉인되지 않은 줄은 at-rest 키 없이 돌던 quvi-data 가 적은 것이다 — 그대로 둔다. 키 없는 quvi-data 는 봉인한 값을 열지 못한다.
            if (AtRestCipher.isSealed(stored) && !cipher.isCurrent(stored)) {
                moved += factors.replaceSecret(f.getUserId(), f.getFactorType(), stored, cipher.reseal(stored));
            }
        }
        return moved;
    }

    /** 새 비밀로 등록을 시작한다 — 끝내지 않은 등록은 갈아 끼운다. 이미 켜져 있으면 등록하지 않는다. */
    @Transactional
    public TotpEnrollment beginEnrollment(String userId) {
        if (on(userId)) {
            throw new AuthRejected(INVALID, 409, "a second factor is already on");
        }
        factors.deleteByUserId(userId);
        TotpEnrollment provisioning = totp.provision(userId);
        factors.save(QuringUserSecondFactor.builder()
                .userId(userId)
                .factorType(Totp.TYPE)
                .secretEnc(cipher.seal(provisioning.secret()))
                .createdAt(now())
                .build());
        return provisioning;
    }

    /** 첫 코드로 등록을 끝내고 새 복구 코드를 <b>이때 한 번만</b> 돌려준다. */
    @Transactional
    public List<String> confirmEnrollment(String userId, String code) {
        guard.requireNotPaused(userId);
        QuringUserSecondFactor pending = factors.findByUserIdAndStatus(userId, QuringUserSecondFactor.PENDING)
                .stream().findFirst()
                .orElseThrow(() -> new AuthRejected(AuthRejected.TICKET_EXPIRED, 409, "no enrollment is pending"));
        String secret = cipher.openWrittenByQuviData(pending.getSecretEnc());
        OptionalLong step = totp.verify(secret, code, pending.getLastStep());
        if (step.isEmpty() || factors.advanceStep(userId, pending.getFactorType(), step.getAsLong()) == 0) {
            throw fail(userId);
        }
        // web_quvi 가 시작한 등록일 수 있다 — 지금 키로 봉인한 값으로 둔다(quvi-data 도 확인할 때 그렇게 한다).
        String sealed = cipher.isCurrent(pending.getSecretEnc()) ? pending.getSecretEnc() : cipher.seal(secret);
        pending.activate(step.getAsLong(), sealed, now());
        factors.save(pending);
        guard.recordSuccess(userId);
        return replaceRecoveryCodes(userId);
    }

    /** 로그인 두 번째 단계 — 켜진 수단의 코드이거나 아직 쓰지 않은 복구 코드면 통과한다. */
    @Transactional
    public Passed verify(String userId, String code) {
        guard.requireNotPaused(userId);
        Passed passed = tryCode(userId, code);
        if (passed == null) {
            throw fail(userId);
        }
        guard.recordSuccess(userId);
        return passed;
    }

    private Passed tryCode(String userId, String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        for (QuringUserSecondFactor f : factors.findByUserIdAndStatus(userId, QuringUserSecondFactor.ACTIVE)) {
            OptionalLong step;
            try {
                step = totp.verify(cipher.openWrittenByQuviData(f.getSecretEnc()), code, f.getLastStep());
            } catch (IllegalStateException e) {
                // 못 여는 등록 하나가 복구 코드까지 막지 않게 — 이유의 이름만 남긴다.
                log.warn("second factor secret does not open: userId={}, {}", LoginAttemptGuard.loggable(userId),
                        e.getMessage());
                continue;
            }
            if (step.isPresent() && factors.advanceStep(userId, f.getFactorType(), step.getAsLong()) == 1) {
                return Passed.TOTP;
            }
        }
        String normalized = normalizeRecoveryCode(code);
        if (normalized != null && consumeRecoveryCode(userId, normalized)) {
            log.warn("second step passed with a recovery code: userId={}", LoginAttemptGuard.loggable(userId));
            return Passed.RECOVERY_CODE;
        }
        return null;
    }

    // web_quvi 가 낸 코드는 quvi-data 의 옛 키로 해시됐을 수 있다 — quvi-data 가 맞춰 보는 차례 그대로 본다.
    private boolean consumeRecoveryCode(String userId, String normalized) {
        if (recoveryCodes.consume(userId, recoveryHash(recoveryKeys.key(), normalized)) == 1) {
            return true;
        }
        for (byte[] legacy : recoveryKeys.legacyKeys()) {
            if (recoveryCodes.consume(userId, recoveryHash(legacy, normalized)) == 1) {
                return true;
            }
        }
        return false;
    }

    private List<String> replaceRecoveryCodes(String userId) {
        recoveryCodes.deleteByUserId(userId);
        byte[] key = recoveryKeys.key();
        List<String> shown = new ArrayList<>();
        LocalDateTime now = now();
        for (int i = 0; i < RECOVERY_CODE_COUNT; i++) {
            StringBuilder raw = new StringBuilder();
            for (int c = 0; c < RECOVERY_CODE_LENGTH; c++) {
                raw.append(RECOVERY_ALPHABET.charAt(RANDOM.nextInt(RECOVERY_ALPHABET.length())));
            }
            recoveryCodes.save(new QuringUserRecoveryCode(userId, recoveryHash(key, raw.toString()), now));
            shown.add(raw.substring(0, 5) + "-" + raw.substring(5));
        }
        return shown;
    }

    // 키 없는 해시면 DB 유출 뒤 50비트를 오프라인으로 맞혀 볼 수 있다 — 배포 키로 서명한다.
    private static String recoveryHash(byte[] key, String normalized) {
        return HexFormat.of().formatHex(DeploymentSecrets.hmac(key, normalized.getBytes(StandardCharsets.UTF_8)));
    }

    private static String normalizeRecoveryCode(String input) {
        String normalized = input.replace("-", "").replace(" ", "").toUpperCase(Locale.ROOT);
        if (normalized.length() != RECOVERY_CODE_LENGTH
                || !normalized.chars().allMatch(ch -> RECOVERY_ALPHABET.indexOf(ch) >= 0)) {
            return null;
        }
        return normalized;
    }

    private AuthRejected fail(String userId) {
        guard.recordFailure(userId);
        log.warn("second factor code did not match: userId={}", LoginAttemptGuard.loggable(userId));
        return new AuthRejected(INVALID, 401, "the code does not match");
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
