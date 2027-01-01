package com.daquv.quvi.dto.approval;

public record ApprovalRuleBody(String action, String source, String approverKind, Long customRoleId, Integer maxDays) {
}
