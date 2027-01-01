package com.daquv.quvi.service.auth.secondfactor;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRecoveryCode;
import com.daquv.quvi.entity.UserSecondFactor;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UserRecoveryCodeRepository;
import com.daquv.quvi.repository.UserSecondFactorRepository;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.auth.LoginAttemptGuard;
import com.daquv.quvi.service.atrest.SecretCipher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.Set;

/**
 * 2차 인증의 등록·확인·해제. 로그인이 비밀번호 뒤에 무엇을 더 요구하는지 정하는 곳이다.
 *
 * <p>계약: 코드를 맞혀 보는 모든 경로(로그인·등록 확인·해제·복구 코드 재발급)는 비밀번호 횟수와 표가 다른
 * {@link LoginAttemptGuard} 를 거친다 — 6자리 코드는 횟수 제한이 없으면 뚫린다. 한도에 닿으면 맞는 코드도 거절된다.
 */
@Slf4j
@Service
public class SecondFactorService {

    public enum Requirement { NONE, VERIFY, ENROLL }

    /** 코드 확인이 어느 길로 통과했는가 — 로그인 기록의 수단이 된다. */
    public enum Passed { TOTP, RECOVERY_CODE }

    public record Status(boolean enabled, boolean pending, boolean requiredByPolicy, long recoveryCodesLeft) {
    }

    private static final int RECOVERY_CODE_COUNT = 10;
    private static final int RECOVERY_CODE_LENGTH = 10;
    // 헷갈리는 글자(0/O, 1/I)를 뺀 32자 — 손으로 옮겨 적는 코드라서.
    private static final String RECOVERY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecondFactorRegistry registry;
    private final UserSecondFactorRepository factorRepository;
    private final UserRecoveryCodeRepository recoveryRepository;
    private final UserRoleService userRoleService;
    private final SecretCipher secretCipher;
    private final RecoveryCodeKey recoveryCodeKey;
    private final LoginAttemptGuard guard;
    private final Set<QuviRole> requiredRoles;

    public SecondFactorService(SecondFactorRegistry registry,
                               UserSecondFactorRepository factorRepository,
                               UserRecoveryCodeRepository recoveryRepository,
                               UserRoleService userRoleService,
                               SecretCipher secretCipher,
                               RecoveryCodeKey recoveryCodeKey,
                               LoginAttemptGuard guard,
                               @Value("${quvi.auth.second-factor.required-roles:}") String requiredRoles) {
        this.registry = registry;
        this.factorRepository = factorRepository;
        this.recoveryRepository = recoveryRepository;
        this.userRoleService = userRoleService;
        this.secretCipher = secretCipher;
        this.recoveryCodeKey = recoveryCodeKey;
        this.guard = guard.separateCount();
        this.requiredRoles = parseRequiredRoles(requiredRoles);
    }

    private static Set<QuviRole> parseRequiredRoles(String csv) {
        Set<QuviRole> roles = EnumSet.noneOf(QuviRole.class);
        if (csv == null) {
            return roles;
        }
        for (String name : csv.split(",")) {
            if (name.isBlank()) {
                continue;
            }
            // 오타를 조용히 넘기면 필수라고 믿은 역할이 필수가 아니다 — 기동에서 멈춘다.
            roles.add(QuviRole.parse(name.trim()).orElseThrow(() -> new IllegalStateException(
                    "quvi.auth.second-factor.required-roles 에 알 수 없는 역할이 있다: " + name.trim())));
        }
        return roles;
    }

    @Transactional(readOnly = true)
    public Requirement requirementFor(User user) {
        if (factorRepository.existsByUserIdAndStatus(user.getUserId(), UserSecondFactor.Status.ACTIVE.name())) {
            return Requirement.VERIFY;
        }
        return requiredByPolicy(user) ? Requirement.ENROLL : Requirement.NONE;
    }

    private boolean requiredByPolicy(User user) {
        if (requiredRoles.isEmpty()) {
            return false;
        }
        return userRoleService.rolesOf(user).stream().anyMatch(requiredRoles::contains);
    }

    @Transactional(readOnly = true)
    public Status statusOf(User user) {
        String id = user.getUserId();
        boolean enabled = factorRepository.existsByUserIdAndStatus(id, UserSecondFactor.Status.ACTIVE.name());
        boolean pending = factorRepository.existsByUserIdAndStatus(id, UserSecondFactor.Status.PENDING.name());
        return new Status(enabled, pending, requiredByPolicy(user), recoveryRepository.countByUserId(id));
    }

    /** 새 비밀을 만들어 등록을 시작한다. 이미 켜져 있으면 거절 — 갈아 끼우려면 먼저 끈다(코드를 보여야 끌 수 있다). */
    @Transactional
    public SecondFactor.Provisioning beginEnrollment(String userId) {
        SecondFactor factor = registry.defaultFactor();
        if (factorRepository.existsByUserIdAndStatus(userId, UserSecondFactor.Status.ACTIVE.name())) {
            throw new BusinessException(ExceptionMessage.SECOND_FACTOR_ALREADY_ENROLLED);
        }
        SecondFactor.Provisioning provisioning = factor.provision(userId);
        factorRepository.save(UserSecondFactor.builder()
                .userId(userId)
                .factorType(factor.type())
                .secretEnc(secretCipher.encrypt(provisioning.secret()))
                .status(UserSecondFactor.Status.PENDING.name())
                .lastStep(0)
                .createdAt(LocalDateTime.now())
                .build());
        return provisioning;
    }

    /** 첫 코드를 받아 등록을 확인하고, 복구 코드를 새로 만들어 <b>이때 한 번만</b> 돌려준다. */
    @Transactional
    public List<String> confirmEnrollment(String userId, String otp) {
        requireNotPaused(userId);
        UserSecondFactor pending = factorRepository.findByUserIdAndStatus(userId, UserSecondFactor.Status.PENDING.name())
                .stream().findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.SECOND_FACTOR_NOT_PENDING));
        OptionalLong step = verifyWith(pending, otp);
        if (step.isEmpty() || factorRepository.advanceStep(userId, pending.getFactorType(), step.getAsLong()) == 0) {
            fail(userId);
        }
        pending.setStatus(UserSecondFactor.Status.ACTIVE.name());
        pending.setLastStep(step.getAsLong());
        pending.setConfirmedAt(LocalDateTime.now());
        // 행을 통째로 다시 쓴다 — 키가 없던 때 시작한 등록의 평문 비밀이면 이때 봉인한다.
        pending.setSecretEnc(secretCipher.reseal(pending.getSecretEnc()));
        factorRepository.save(pending);
        guard.recordSuccess(userId);
        return replaceRecoveryCodes(userId);
    }

    /**
     * 로그인 두 번째 단계의 코드 확인. 켜진 수단의 코드이거나 복구 코드면 통과한다.
     *
     * @throws BusinessException {@code INVALID_SECOND_FACTOR}, 한도에 닿았으면 {@code LOGIN_PAUSED}
     */
    @Transactional
    public Passed verifyLogin(String userId, String otp) {
        requireNotPaused(userId);
        Passed passed = tryCode(userId, otp);
        if (passed == null) {
            fail(userId);
        }
        guard.recordSuccess(userId);
        return passed;
    }

    /** 끄기 — 코드를 보여야 한다. 역할 정책이 필수로 걸어 둔 계정은 끌 수 없다. */
    @Transactional
    public void disable(User user, String otp) {
        verifyLogin(user.getUserId(), otp);
        if (requiredByPolicy(user)) {
            throw new BusinessException(ExceptionMessage.SECOND_FACTOR_REQUIRED_BY_POLICY);
        }
        purge(user.getUserId());
    }

    @Transactional
    public List<String> regenerateRecoveryCodes(String userId, String otp) {
        verifyLogin(userId, otp);
        return replaceRecoveryCodes(userId);
    }

    /** 운영자나 배포 설정이 등록을 푼다. 복구 코드도 함께 지운다. */
    @Transactional
    public void reset(String userId) {
        purge(userId);
        guard.recordSuccess(userId);
    }

    private void purge(String userId) {
        factorRepository.deleteByUserId(userId);
        recoveryRepository.deleteByUserId(userId);
    }

    private Passed tryCode(String userId, String otp) {
        if (otp == null || otp.isBlank()) {
            return null;
        }
        for (UserSecondFactor factor : factorRepository.findByUserIdAndStatus(userId, UserSecondFactor.Status.ACTIVE.name())) {
            OptionalLong step = verifyWith(factor, otp);
            if (step.isPresent() && factorRepository.advanceStep(userId, factor.getFactorType(), step.getAsLong()) == 1) {
                return Passed.TOTP;
            }
        }
        String normalized = normalizeRecoveryCode(otp);
        if (normalized != null && consumeRecoveryCode(userId, normalized)) {
            log.warn("복구 코드로 2차 인증을 통과했다: userId={}", userId);
            return Passed.RECOVERY_CODE;
        }
        return null;
    }

    private boolean consumeRecoveryCode(String userId, String normalized) {
        if (consumeRecoveryCodeHash(userId, hmac(recoveryCodeKey.key(), normalized))) {
            return true;
        }
        for (byte[] legacyKey : recoveryCodeKey.legacyKeys()) {
            if (consumeRecoveryCodeHash(userId, hmac(legacyKey, normalized))) {
                return true;
            }
        }
        return false;
    }

    private boolean consumeRecoveryCodeHash(String userId, String hash) {
        return recoveryRepository.consume(userId, hash) == 1;
    }

    private OptionalLong verifyWith(UserSecondFactor stored, String otp) {
        try {
            return registry.find(stored.getFactorType())
                    .map(f -> f.verify(secretCipher.open(stored.getSecretEnc()), otp, stored.getLastStep()))
                    .orElse(OptionalLong.empty());
        } catch (IllegalStateException e) {
            // 키가 바뀌어 못 여는 등록 하나가 로그인을 막으면 복구 코드까지 닿지 못한다.
            log.warn("2차 인증 비밀을 열지 못했다: userId={}, factor={}: {}",
                    stored.getUserId(), stored.getFactorType(), e.getMessage());
            return OptionalLong.empty();
        }
    }

    private List<String> replaceRecoveryCodes(String userId) {
        recoveryRepository.deleteByUserId(userId);
        recoveryRepository.flush();
        List<String> shown = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < RECOVERY_CODE_COUNT; i++) {
            StringBuilder raw = new StringBuilder();
            for (int c = 0; c < RECOVERY_CODE_LENGTH; c++) {
                raw.append(RECOVERY_ALPHABET.charAt(RANDOM.nextInt(RECOVERY_ALPHABET.length())));
            }
            recoveryRepository.save(UserRecoveryCode.builder()
                    .userId(userId).codeHash(hmac(recoveryCodeKey.key(), raw.toString())).createdAt(now).build());
            shown.add(raw.substring(0, 5) + "-" + raw.substring(5));
        }
        return shown;
    }

    /** 사람이 입력한 모양(하이픈·공백·소문자 허용)을 접는다. 복구 코드 모양이 아니면 null. */
    private static String normalizeRecoveryCode(String input) {
        String normalized = input.replace("-", "").replace(" ", "").toUpperCase(Locale.ROOT);
        if (normalized.length() != RECOVERY_CODE_LENGTH
                || !normalized.chars().allMatch(ch -> RECOVERY_ALPHABET.indexOf(ch) >= 0)) {
            return null;
        }
        return normalized;
    }

    private static String hmac(byte[] key, String normalized) {
        try {
            // 키 없는 해시면 DB 유출 뒤 50비트를 오프라인으로 맞혀 볼 수 있다 — 배포 키로 서명한다.
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private void requireNotPaused(String userId) {
        guard.requireNotPaused(userId);
    }

    private void fail(String userId) {
        guard.recordFailure(userId);
        log.warn("2차 인증 코드 불일치: userId={}", userId);
        throw new BusinessException(ExceptionMessage.INVALID_SECOND_FACTOR);
    }
}
