package com.daquv.quvi.service.auth.secondfactor;

import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRecoveryCode;
import com.daquv.quvi.entity.UserSecondFactor;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UserRecoveryCodeRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserSecondFactorRepository;
import com.daquv.quvi.service.atrest.DeploymentSecrets;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.auth.LoginAttemptGuard;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * boundary — 2차 인증이 실제 H2·JPA 위에서 한 바퀴 도는가: 등록 → 확인 → 로그인 코드 → 재사용 거절 → 복구 코드 → 해제 정책.
 * 단위 테스트가 못 잡는 repo 매핑·원자적 단계 갱신(update ... where last_step < :step)이 여기서 걸린다.
 * Rule: AR-I23
 */
class SecondFactorServiceIntegrationTest extends BaseIntegrationTest {

    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private SecondFactorService service;
    @Autowired private SecondFactorRegistry registry;
    @Autowired private UserSecondFactorRepository factorRepository;
    @Autowired private UserRecoveryCodeRepository recoveryRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleService userRoleService;
    @Autowired private SecretCipher secretCipher;
    @Autowired private McpOAuthSigningKey signingKey;
    @Autowired private RecoveryCodeKey recoveryCodeKey;
    @Autowired private DeploymentSecrets deploymentSecrets;
    @Autowired private LoginAttemptGuard guard;
    @Autowired private PlatformTransactionManager transactionManager;

    private final TotpSecondFactor totp = new TotpSecondFactor("quvi", Clock.systemUTC());

    private User newUser(String id) {
        return userRepository.save(User.builder().userId(id).userPwd("x").userNm(id).build());
    }

    /** 지금 단계에서 {@code offset} 칸 떨어진 코드. 0 은 확인에, +1 은 그다음 로그인에 쓴다(시계 어긋남 허용 범위 안). */
    private String codeFor(String secret, long offset) {
        return totp.codeAt(Base32.decode(secret), totp.currentStep() + offset);
    }

    private String enroll(User user) {
        String secret = service.beginEnrollment(user.getUserId()).secret();
        service.confirmEnrollment(user.getUserId(), codeFor(secret, 0));
        return secret;
    }

    private UserSecondFactor activeFactorOf(String userId) {
        return factorRepository.findByUserIdAndStatus(userId, UserSecondFactor.Status.ACTIVE.name())
                .stream().findFirst().orElseThrow();
    }

    @Test
    void enrollmentTurnsLoginIntoAChallengeAndHandsOutTenRecoveryCodesOnce() {
        User user = newUser("sf-enroll");
        assertThat(service.requirementFor(user)).isEqualTo(SecondFactorService.Requirement.NONE);

        String secret = service.beginEnrollment("sf-enroll").secret();
        assertThat(service.requirementFor(user)).as("확인 전에는 아직 걸리지 않는다")
                .isEqualTo(SecondFactorService.Requirement.NONE);
        List<String> codes = service.confirmEnrollment("sf-enroll", codeFor(secret, 0));

        assertThat(codes).hasSize(10).doesNotHaveDuplicates().allMatch(c -> c.matches("[A-Z2-9]{5}-[A-Z2-9]{5}"));
        assertThat(service.requirementFor(user)).isEqualTo(SecondFactorService.Requirement.VERIFY);
        assertThat(recoveryRepository.countByUserId("sf-enroll")).isEqualTo(10);
    }

    @Test
    void aCodeAlreadyUsedIsRefusedAndALaterStepIsAccepted() {
        User user = newUser("sf-replay");
        String secret = enroll(user);

        assertThatThrownBy(() -> service.verifyLogin("sf-replay", codeFor(secret, 0)))
                .as("등록을 확인한 그 코드는 이미 쓰였다")
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getMessage()).isEqualTo(ExceptionMessage.INVALID_SECOND_FACTOR.getMessage()));

        String next = codeFor(secret, 1);
        assertThat(service.verifyLogin("sf-replay", next)).isEqualTo(SecondFactorService.Passed.TOTP);
        assertThatThrownBy(() -> service.verifyLogin("sf-replay", next)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aRecoveryCodeWorksOnceAndIsTakenInAnyCaseOrSeparator() {
        User user = newUser("sf-recovery");
        String secret = service.beginEnrollment("sf-recovery").secret();
        List<String> codes = service.confirmEnrollment("sf-recovery", codeFor(secret, 0));
        String typed = codes.get(0).toLowerCase().replace("-", " ");

        assertThat(service.verifyLogin("sf-recovery", typed)).isEqualTo(SecondFactorService.Passed.RECOVERY_CODE);
        assertThatThrownBy(() -> service.verifyLogin("sf-recovery", codes.get(0))).isInstanceOf(BusinessException.class);
        assertThat(recoveryRepository.countByUserId("sf-recovery")).isEqualTo(9);
    }

    @Test
    void aSecretStoredAsPlaintextWhileEncryptionWasOffStillVerifiesAfterTheKeyIsOn() {
        newUser("sf-plain");
        String secret = enroll(userRepository.findById("sf-plain").orElseThrow());
        var stored = activeFactorOf("sf-plain");
        stored.setSecretEnc(secret);
        factorRepository.saveAndFlush(stored);

        assertThat(service.verifyLogin("sf-plain", codeFor(secret, 1))).isEqualTo(SecondFactorService.Passed.TOTP);
    }

    // invariant: 암호화가 켜진 배포의 저장은 평문 비밀을 쓰지 않는다 — 키가 없던 때 시작한 등록을 키가 켜진 뒤 확인해도 마찬가지다.
    @Test
    void confirmingAnEnrollmentBegunWhileEncryptionWasOffSealsItsSecret() {
        newUser("sf-begun-off");
        SecondFactorService encryptionOff = serviceWith(SecretCipher.disabled());
        String secret = encryptionOff.beginEnrollment("sf-begun-off").secret();
        assertThat(factorRepository.findByUserId("sf-begun-off").get(0).getSecretEnc()).isEqualTo(secret);

        SecretCipher keyed = SecretCipher.withKey(new byte[32]);
        serviceWith(keyed).confirmEnrollment("sf-begun-off", codeFor(secret, 0));

        String stored = activeFactorOf("sf-begun-off").getSecretEnc();
        assertThat(SecretCipher.isMarked(stored)).isTrue();
        assertThat(keyed.open(stored)).isEqualTo(secret);
    }

    private SecondFactorService serviceWith(SecretCipher cipher) {
        return new SecondFactorService(registry, factorRepository, recoveryRepository,
                userRoleService, cipher, recoveryCodeKey, guard, "");
    }

    @Test
    void aSecretThatCannotBeOpenedDoesNotBlockTheRecoveryCode() {
        newUser("sf-lost-key");
        String secret = service.beginEnrollment("sf-lost-key").secret();
        List<String> codes = service.confirmEnrollment("sf-lost-key", codeFor(secret, 0));
        var stored = activeFactorOf("sf-lost-key");
        stored.setSecretEnc(SecretCipher.MARKER + "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA");
        factorRepository.saveAndFlush(stored);

        assertThat(service.verifyLogin("sf-lost-key", codes.get(0))).isEqualTo(SecondFactorService.Passed.RECOVERY_CODE);
    }

    @Test
    void recoveryCodesStillPassAfterTheAtRestKeyChanges() {
        newUser("sf-rotated");
        String secret = service.beginEnrollment("sf-rotated").secret();
        List<String> codes = service.confirmEnrollment("sf-rotated", codeFor(secret, 0));

        assertThat(afterAtRestKeyChange().verifyLogin("sf-rotated", codes.get(0)))
                .isEqualTo(SecondFactorService.Passed.RECOVERY_CODE);
    }

    @Test
    void aRecoveryCodeHashedUnderTheDerivedSigningKeyBeforeStillPassesAfterTheAtRestKeyChanges() throws Exception {
        newUser("sf-legacy");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(signingKey.derive("quvi-second-factor-recovery-v1"), "HmacSHA256"));
        String legacyHash = HexFormat.of().formatHex(mac.doFinal("ABCDE23456".getBytes(StandardCharsets.UTF_8)));
        recoveryRepository.saveAndFlush(UserRecoveryCode.builder()
                .userId("sf-legacy").codeHash(legacyHash).createdAt(LocalDateTime.now()).build());
        recoveryCodeKey.keepLegacyKeys();

        assertThat(afterAtRestKeyChange().verifyLogin("sf-legacy", "abcde-23456"))
                .isEqualTo(SecondFactorService.Passed.RECOVERY_CODE);
        assertThat(recoveryRepository.countByUserId("sf-legacy")).isZero();
    }

    // at-rest 키가 바뀌면 거기서 파생하는 배포 서명 키도 바뀐다. 복구 코드 키와 떠 둔 옛 키는 다시 암호화돼 같은 값으로 따라온다.
    private SecondFactorService afterAtRestKeyChange() {
        String otherAtRestKey = Base64.getEncoder().encodeToString(new byte[32]);
        RecoveryCodeKey sameStoredKeys = new RecoveryCodeKey(secretCipher, deploymentSecrets,
                new McpOAuthSigningKey(otherAtRestKey, deploymentSecrets), transactionManager);
        return new SecondFactorService(registry, factorRepository, recoveryRepository,
                userRoleService, secretCipher, sameStoredKeys, guard, "");
    }

    @Test
    void repeatedWrongCodesPauseTheSecondStepEvenForTheRightCode() {
        User user = newUser("sf-pause");
        String secret = enroll(user);

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> service.verifyLogin("sf-pause", "000000")).isInstanceOf(BusinessException.class);
        }

        assertThatThrownBy(() -> service.verifyLogin("sf-pause", codeFor(secret, 1)))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getMessage()).isEqualTo(ExceptionMessage.LOGIN_PAUSED.getMessage()));
        assertThat(guard.isPaused("sf-pause")).as("비밀번호 단계의 한도와 섞이지 않는다").isFalse();
    }

    @Test
    void passwordFailuresOnAnIdShapedLikeTheOldPrefixDoNotPauseAnotherPersonsSecondStep() {
        User user = newUser("sf-alice");
        String secret = enroll(user);

        for (int i = 0; i < 5; i++) {
            guard.recordFailure("2fa:sf-alice");
        }

        assertThat(service.verifyLogin("sf-alice", codeFor(secret, 1))).isEqualTo(SecondFactorService.Passed.TOTP);
    }

    @Test
    void aRoleThatRequiresItCannotLogInWithoutEnrollingAndCannotTurnItOff() {
        User admin = newUser("sf-admin");
        UserFixtures.grant(userRoleRepository, "sf-admin", Set.of(QuviRole.ACCESS_ADMIN));
        SecondFactorService strict = new SecondFactorService(registry, factorRepository, recoveryRepository,
                userRoleService, secretCipher, recoveryCodeKey, guard, "ACCESS_ADMIN");

        assertThat(strict.requirementFor(admin)).isEqualTo(SecondFactorService.Requirement.ENROLL);
        assertThat(service.requirementFor(admin)).as("정책이 없는 배포는 묻지 않는다")
                .isEqualTo(SecondFactorService.Requirement.NONE);

        String secret = strict.beginEnrollment("sf-admin").secret();
        strict.confirmEnrollment("sf-admin", codeFor(secret, 0));
        assertThatThrownBy(() -> strict.disable(admin, codeFor(secret, 1)))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getMessage()).isEqualTo(ExceptionMessage.SECOND_FACTOR_REQUIRED_BY_POLICY.getMessage()));
        assertThat(strict.requirementFor(admin)).isEqualTo(SecondFactorService.Requirement.VERIFY);
    }

    @Test
    void anOrdinaryUserCanTurnItOffWithACodeAndResetClearsEverything() {
        User user = newUser("sf-off");
        String secret = enroll(user);

        service.disable(user, codeFor(secret, 1));

        assertThat(service.requirementFor(user)).isEqualTo(SecondFactorService.Requirement.NONE);
        assertThat(factorRepository.findByUserId("sf-off")).isEmpty();
        assertThat(recoveryRepository.countByUserId("sf-off")).isZero();

        User other = newUser("sf-reset");
        enroll(other);
        service.reset("sf-reset");
        assertThat(service.requirementFor(other)).isEqualTo(SecondFactorService.Requirement.NONE);
    }

    @Test
    void enrollingTwiceWhileActiveIsRefused() {
        User user = newUser("sf-twice");
        enroll(user);

        assertThatThrownBy(() -> service.beginEnrollment("sf-twice")).isInstanceOfSatisfying(BusinessException.class, e ->
                assertThat(e.getMessage()).isEqualTo(ExceptionMessage.SECOND_FACTOR_ALREADY_ENROLLED.getMessage()));
    }

    @Test
    void anUnknownRoleInThePolicyStopsStartup() {
        assertThatThrownBy(() -> new SecondFactorService(registry, factorRepository, recoveryRepository,
                userRoleService, secretCipher, recoveryCodeKey, guard, "SYSTEM_ADMIN,NOT_A_ROLE"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("NOT_A_ROLE");
    }
}
