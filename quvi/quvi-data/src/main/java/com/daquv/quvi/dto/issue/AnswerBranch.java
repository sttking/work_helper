package com.daquv.quvi.dto.issue;

/**
 * 답을 받은 agent 가 고칠 수 있는 Branch 하나. {@code mine} 은 그 사람의 답을 agent 가 고쳐 온 Branch 다.
 * {@code createdByName} 은 이름이 없는 계정이면 null 이다.
 */
public record AnswerBranch(Long versionId, String name, String createdBy, String createdByName, boolean mine) {
}
