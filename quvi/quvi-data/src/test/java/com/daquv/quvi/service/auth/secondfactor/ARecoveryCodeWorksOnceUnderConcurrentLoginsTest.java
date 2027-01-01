package com.daquv.quvi.service.auth.secondfactor;

import com.daquv.quvi.repository.UserRecoveryCodeRepository;
import com.daquv.quvi.repository.UserSecondFactorRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>복구 코드는 한 번만 통과한다, 같은 코드로 동시에 로그인해도.</b> 정확히 한 로그인이 통과하고 나머지는
 * 코드 불일치로 거절된다 — 낙관적 잠금 실패 같은 다른 예외로 새지 않는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 두 로그인이 같은 행을 두고 겹치는 일은 커밋과 실제 행 lock 이 있어야 재현된다.
 *
 * Rule: AR-I23
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class ARecoveryCodeWorksOnceUnderConcurrentLoginsTest extends BaseIntegrationTest {

    // 일시 중지 한도(기본 5)보다 적게 — 진 쪽의 실패가 쌓여 이긴 쪽까지 LOGIN_PAUSED 로 막히지 않게.
    private static final int LOGINS = 4;
    private static final int ROUNDS = 10;

    @Autowired private SecondFactorService service;
    @Autowired private UserSecondFactorRepository factorRepository;
    @Autowired private UserRecoveryCodeRepository recoveryRepository;
    @Autowired private UserRepository userRepository;

    private final TotpSecondFactor totp = new TotpSecondFactor("quvi", Clock.systemUTC());
    private final String idPrefix = "sf-race-" + (System.nanoTime() % 1_000_000) + "-";
    private final List<String> created = new ArrayList<>();

    @AfterEach
    void removeUsers() {
        for (String id : created) {
            factorRepository.deleteAll(factorRepository.findByUserId(id));
            recoveryRepository.deleteAll(recoveryRepository.findAll().stream()
                    .filter(code -> code.getUserId().equals(id)).toList());
            userRepository.deleteById(id);
        }
    }

    @Test
    void sameRecoveryCodeAtOncePassesExactlyOneLogin() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(LOGINS);
        try {
            for (int round = 0; round < ROUNDS; round++) {
                // 한 바퀴에 한 사람 — 앞 바퀴의 실패 수가 다음 바퀴의 일시 중지로 넘어오지 않게.
                String userId = idPrefix + round;
                String code = enrollAndTakeOneRecoveryCode(userId);

                CyclicBarrier start = new CyclicBarrier(LOGINS);
                List<Future<SecondFactorService.Passed>> results = new ArrayList<>();
                for (int i = 0; i < LOGINS; i++) {
                    results.add(pool.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        return service.verifyLogin(userId, code);
                    }));
                }

                int passed = 0;
                for (Future<SecondFactorService.Passed> result : results) {
                    try {
                        assertThat(result.get(30, TimeUnit.SECONDS))
                                .isEqualTo(SecondFactorService.Passed.RECOVERY_CODE);
                        passed++;
                    } catch (ExecutionException e) {
                        assertThat(e.getCause())
                                .as("진 로그인은 코드 불일치로 거절돼야 한다")
                                .isInstanceOfSatisfying(BusinessException.class, refused ->
                                        assertThat(refused.getExceptionMessage())
                                                .isEqualTo(ExceptionMessage.INVALID_SECOND_FACTOR));
                    }
                }
                assertThat(passed).as("round %d", round).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private String enrollAndTakeOneRecoveryCode(String userId) {
        userRepository.save(User.builder().userId(userId).userPwd("x").userNm(userId).build());
        created.add(userId);
        String secret = service.beginEnrollment(userId).secret();
        List<String> codes = service.confirmEnrollment(userId,
                totp.codeAt(Base32.decode(secret), totp.currentStep()));
        return codes.get(0);
    }
}
