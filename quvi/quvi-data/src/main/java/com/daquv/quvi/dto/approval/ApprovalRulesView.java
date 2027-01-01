package com.daquv.quvi.dto.approval;

import java.util.List;

/**
 * @param externalAvailable 이 배포가 바깥 승인 방식을 쓰도록 설정됐는가 — 아니면 규칙의 승인 방식으로 EXTERNAL 을 고를 수 없다
 * @param actions           승인이 필요한 동작의 목록(제품이 정한다)
 */
public record ApprovalRulesView(boolean externalAvailable, List<String> actions, List<Rule> rules) {

    public record Rule(String action, String source, String approverKind, Long customRoleId, String customRoleName,
                       int maxDays) {
    }
}
