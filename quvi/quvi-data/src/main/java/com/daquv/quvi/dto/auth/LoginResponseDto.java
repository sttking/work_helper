package com.daquv.quvi.dto.auth;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class LoginResponseDto {
    private String user_id;

    /**
     * 아직 자기 비밀번호를 갖지 않은 계정(배포 설정에서 온 첫 System Admin). 로그인 자체는 통과시키고 표시만
     * 실어 보낸다 — 여기서 막으면 비밀번호를 바꿀 화면에도 못 들어간다.
     */
    private Boolean mustChangePassword;

    /**
     * 비밀번호 뒤에 남은 단계({@code VERIFY} 코드 입력 · {@code ENROLL} 등록). 비어 있으면 로그인이 끝난 것이다.
     * 값이 있는 동안 이 응답은 <b>로그인이 아니다</b> — {@link #challengeToken} 으로 다음 단계를 이어야 한다.
     */
    private String secondFactor;

    private String challengeToken;
}
