package com.daquv.quvi.dto.auth;

import java.util.List;

/**
 * UI 점검 문이 세울 수 있는 계정 한 줄 — 문을 지키는 쪽(web_quvi)이 계정 행({@link UserResponseDto})과 같은 칸 이름으로 읽는다.
 *
 * <p>계약: 이름·이메일·만료·발급 사유·비밀번호 칸이 없다. 사람을 알아보는 값은 로그인 id 뿐이고, {@code uiProbe} 는
 * 저장된 허락의 코드({@code UiProbeMode#code}) 그대로다 — 문이 실제로 줄 정도의 판정은 문 쪽 몫이다.
 *
 * @param roles 역할 이름 — 운영자가 준 것과 IdP 로 선 것을 합쳐 한 번씩
 */
public record UiProbeAccountDto(String userId, Integer uiProbe, Long universeId, String universeName,
                                List<String> roles) {
}
