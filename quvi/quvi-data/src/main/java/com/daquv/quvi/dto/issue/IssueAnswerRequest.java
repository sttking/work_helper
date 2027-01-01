package com.daquv.quvi.dto.issue;

import java.util.List;

/** 질문에 답한다. {@code labels}·{@code text} 중 하나는 있어야 한다. {@code branchVersionId} 는 답과 함께 기록할 Branch 이고 비워도 된다. */
public record IssueAnswerRequest(List<String> labels, String text, Long branchVersionId) {
}
