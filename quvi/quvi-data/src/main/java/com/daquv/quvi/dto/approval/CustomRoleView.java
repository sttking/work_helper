package com.daquv.quvi.dto.approval;

/** @param holders 지금 그 Custom Role 을 쥔 사람 수 */
public record CustomRoleView(Long id, String name, String description, long holders) {
}
