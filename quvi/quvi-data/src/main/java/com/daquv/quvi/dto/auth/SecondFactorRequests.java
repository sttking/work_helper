package com.daquv.quvi.dto.auth;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 2차 인증 요청 본문들. 필드 이름 {@code otp}·{@code challengeToken} 은 일부러다 — Audit Log 가 요청 본문을 요약에 싣는데
 * 비밀 이름 목록에 걸려야 코드와 증표가 값 그대로 남지 않는다.
 */
public final class SecondFactorRequests {

    // 로그인 단계의 형식 거절 사유는 Audit Log 의 막힌 로그인 줄에 그대로 실린다.
    private static final String TICKET_MISSING = "2차 인증 단계가 올바르지 않습니다. 처음부터 다시 로그인해 주세요.";
    private static final String CODE_MISSING = "인증 코드를 입력해 주세요.";

    private SecondFactorRequests() {
    }

    /** 로그인 두 번째 단계 — 비밀번호 뒤에 받은 증표와 코드. */
    public record Verify(@NotBlank(message = TICKET_MISSING) String challengeToken,
                         @NotBlank(message = CODE_MISSING) String otp) {
        @Override
        public String toString() {
            return "Verify[challengeToken=" + mask(challengeToken) + ", otp=" + mask(otp) + "]";
        }
    }

    /** 등록 시작 — 비밀번호만 통과한 필수 계정이 증표로 등록을 연다. */
    public record Challenge(@NotBlank(message = TICKET_MISSING) String challengeToken) {
        @Override
        public String toString() {
            return "Challenge[challengeToken=" + mask(challengeToken) + "]";
        }
    }

    public record Otp(@NotBlank String otp) {
        @Override
        public String toString() {
            return "Otp[otp=" + mask(otp) + "]";
        }
    }

    /** 등록 안내 — 인증 앱에 넣을 비밀과 그 등록 주소. */
    public record Provisioning(String secret, String uri) {
        @Override
        public String toString() {
            return "Provisioning[secret=" + mask(secret) + ", uri=" + mask(uri) + "]";
        }
    }

    public record RecoveryCodes(List<String> recoveryCodes) {
        @Override
        public String toString() {
            return "RecoveryCodes[recoveryCodes=" + mask(recoveryCodes) + "]";
        }
    }

    /** 필수 계정이 등록을 마치면 로그인도 끝난다 — 로그인 응답에 복구 코드가 같이 실린다. */
    public record EnrollLogin(String user_id, Boolean mustChangePassword, List<String> recoveryCodes) {
        @Override
        public String toString() {
            return "EnrollLogin[user_id=" + user_id + ", mustChangePassword=" + mustChangePassword
                    + ", recoveryCodes=" + mask(recoveryCodes) + "]";
        }
    }

    // record 의 기본 toString 은 비밀·복구 코드·증표·코드를 그대로 찍는다 — Spring web 을 DEBUG 로 올리면 요청·응답 본문이
    // 이 문자열로 로그에 남고, 등록 비밀은 오래 살아 그 로그를 읽은 누구나 그 계정의 코드를 만들 수 있다.
    private static String mask(Object value) {
        return value == null ? null : "****";
    }
}
