package com.daquv.quvi.service.sql;

import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;

import lombok.RequiredArgsConstructor;

/**
 * 사람이 유발하지 않은 실행의 주체 — 그 실행을 책임지기로 한 사람이 지금도 유효한가.
 *
 * <p>판정이 한 자리에 있는 이유: Operator 가 사는 자리는 셋(semantic column·Code Mapping·연결 설정)이지만 무효의 뜻은
 * 하나다. 경로마다 따로 물으면 어느 경로가 더 헐거운지를 아무도 모르는 상태가 된다.
 *
 * <p>⛔ 무효일 때 다른 신원으로 대신하지 말 것 — 그 순간 이 개념이 없애려던 상태, 아무도 고르지 않은
 * 주체로 돌아간다. 호출자가 할 일은 대체가 아니라 <b>멈추고 그 사실을 남기는 것</b>이다.
 */
@Component
@RequiredArgsConstructor
public class DesignatedOperator {

    private final UserRepository userRepository;

    /**
     * @return 그 실행이 멈출 사유. Operator 가 유효하면 {@code null} — 사유는 그대로 사람이 보는 자리
     *         (수집 상태 · 원천 읽기 실패 · pool 상태)에 실린다
     */
    public String rejectionFor(String operatorUserId) {
        if (operatorUserId == null || operatorUserId.isBlank()) {
            return "Operator 가 정해져 있지 않아 실행하지 않았습니다 — 신원을 비운 채 고객 DB 로 나가지 않습니다.";
        }
        // 행이 있는지만 물으면 회수·만료된 계정이 남는다 — 둘 다 행을 지우지 않는다. 들어올 수 없는 사람의 권한으로는 나가지 않는다.
        if (userRepository.findLive(operatorUserId).filter(User::isUsableNow).isEmpty()) {
            return "Operator '" + operatorUserId + "' 가 더 이상 유효하지 않아 실행하지 않았습니다"
                    + " — 다른 신원으로 대신하지 않습니다.";
        }
        return null;
    }

    public boolean isValid(String operatorUserId) {
        return rejectionFor(operatorUserId) == null;
    }
}
