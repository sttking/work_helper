package com.daquv.quvi.service.auth.secondfactor;

import java.util.OptionalLong;

/**
 * 2차 인증 수단 한 종류. 새 수단은 이 인터페이스를 구현한 빈 하나를 더하면 {@link SecondFactorRegistry} 가 집는다.
 *
 * <p>계약: 한 번 보낸 코드를 사람이 입력하는 수단을 위한 모양이다. 챌린지-응답이 필요한 수단(WebAuthn 등)은
 * {@code provision}·{@code verify} 사이에 서버 상태가 끼므로 이 인터페이스를 넓혀야 한다.
 */
public interface SecondFactor {

    /** 등록 행의 {@code factor_type} 에 그대로 실리는 이름. 한 번 정하면 바꾸지 않는다. */
    String type();

    /** 새 비밀을 만들고 사람에게 보여 줄 등록 안내를 돌려준다. 저장은 호출한 쪽이 한다. */
    Provisioning provision(String userId);

    /**
     * @param secret   등록 때 만든 비밀의 원문
     * @param lastStep 이미 받아들인 마지막 단계 — 이 값 이하의 단계로 맞는 코드는 거절한다(재사용 방지)
     * @return 받아들인 단계. 맞지 않거나 이미 쓴 단계면 비어 있다
     */
    OptionalLong verify(String secret, String response, long lastStep);

    /** @param secret 저장할 비밀 원문 @param uri 인증 앱이 읽는 등록 주소 */
    record Provisioning(String secret, String uri) {
        // record 의 기본 toString 은 비밀을 그대로 찍는다 — 로그에 남은 비밀로 누구나 그 계정의 코드를 만들 수 있다.
        @Override
        public String toString() {
            return "Provisioning[secret=" + (secret == null ? null : "****")
                    + ", uri=" + (uri == null ? null : "****") + "]";
        }
    }
}
