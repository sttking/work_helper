package com.daquv.quvi.service.auth;

import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.config.security.UnknownUserPassword;
import com.daquv.quvi.dto.auth.LoginResponseDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorService;
import com.daquv.quvi.service.auth.secondfactor.SecondFactorTicket;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {
    private final UserRepository quviUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptGuard loginAttemptGuard;
    private final SecondFactorService secondFactorService;
    private final SecondFactorTicket secondFactorTicket;
    private final SystemExpiry systemExpiry;
    private final PasswordLogin passwordLogin;

    /**
     * 로그인 처리: 비밀번호 검증 후 User 반환 (session 저장은 Controller에서)
     */
    public LoginResponseDto login(LoginRequestDto requestDto) {
        String userId = requestDto.getUserId();
        String password = requestDto.getPassword();

        // 닫힌 문은 무엇보다 먼저다 — 비밀번호도 일시 중지도 보지 않는다.
        passwordLogin.requireEnabled();

        // 만료일 체크
        systemExpiry.requireNotExpired();

        loginAttemptGuard.requireNotPaused(userId);

        // 사용자 조회 (userId만으로 조회 - globally unique)
        User quviUser = quviUserRepository.findLive(userId)
                .orElseThrow(() -> {
                    log.warn("사용자를 찾을 수 없음: userId={}", LoginAttemptGuard.loggable(userId));
                    // 없는 id 도 센다 — 세지 않으면 멈추는지 여부로 id 의 존재를 알아낸다. 걸린 시간도 같게 한다.
                    UnknownUserPassword.check(passwordEncoder, password);
                    loginAttemptGuard.recordFailure(userId);
                    return new BusinessException(ExceptionMessage.INVALID_CREDENTIALS);
                });

        validatePassword(quviUser, password, userId);
        loginAttemptGuard.recordSuccess(userId);
        // 비밀번호가 맞은 뒤에 잰다 — 앞에서 재면 틀린 비밀번호로도 계정이 만료·회수됐는지 알아낸다.
        requireUsable(quviUser);

        log.info("DB 인증 성공: {}", userId);

        LoginResponseDto.LoginResponseDtoBuilder response = LoginResponseDto.builder()
                .user_id(quviUser.getUserId())
                .mustChangePassword(quviUser.getMustChangePassword());
        // 비밀번호는 통과했지만 로그인은 아직이다 — 증표만 쥐여 다음 단계로 보낸다.
        SecondFactorService.Requirement requirement = secondFactorService.requirementFor(quviUser);
        if (requirement != SecondFactorService.Requirement.NONE) {
            boolean enroll = requirement == SecondFactorService.Requirement.ENROLL;
            response.secondFactor(requirement.name()).challengeToken(secondFactorTicket.issue(quviUser.getUserId(),
                    enroll ? SecondFactorTicket.Purpose.ENROLL : SecondFactorTicket.Purpose.VERIFY));
        }
        return response.build();
    }

    /**
     * 인증된 사용자의 User 엔티티 반환 (session 저장용)
     */
    public User getAuthenticatedUser(String userId) {
        User user = quviUserRepository.findLive(userId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_CREDENTIALS));
        // 2차 인증을 끝내는 자리도 여기로 온다 — 비밀번호와 코드 사이에 회수됐거나 만료가 지났을 수 있다.
        requireUsable(user);
        return user;
    }

    /** 대상이 있는 사람인지 — 운영자가 남의 계정을 만지기 전에 부른다. 없으면 {@code NOT_FOUND}. */
    public User requireExistingUser(String userId) {
        return quviUserRepository.findLive(userId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    private static void requireUsable(User user) {
        if (!user.isUsableNow()) {
            log.warn("만료·회수된 계정의 로그인 거부: userId={}", user.getUserId());
            throw new BusinessException(ExceptionMessage.ACCOUNT_UNAVAILABLE);
        }
    }

    private void validatePassword(User user, String password, String userId) {
        if (!passwordEncoder.matches(password, user.getUserPwd())) {
            log.warn("비밀번호 불일치: {}", LoginAttemptGuard.loggable(userId));
            loginAttemptGuard.recordFailure(userId);
            throw new BusinessException(ExceptionMessage.INVALID_CREDENTIALS);
        }
    }
}
