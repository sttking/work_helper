package com.daquv.quvi.dto.approval;

import java.util.List;

/** {@code page} 는 요청한 0-based 쪽이다. */
public record ApprovalRequestPage(List<ApprovalRequestView> content, long total, int page, int size) {
}
