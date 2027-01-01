package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * EditVersions 의 인자 — op 와 카드에 설 값. op 마다 제 칸만 읽는다: title·description 은 Pull Request 열기, branchName 은 Branch
 * 고치기, message 는 Branch 고치기와 첫 main 만들기, entries 는 Pull Request 열기·부분 merge·되돌리기, resolutions 는 rebase,
 * verdict·comment 는 Pull Request 판정, reason 은 Pull Request 닫기, test 는 op test 가 돌릴 미리보기.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BranchCardArgs(String op, Long versionId, String title, String description, List<String> entries,
                             String branchName, String message, List<Resolution> resolutions, String verdict,
                             String comment, String reason, String test) {

    /** rebase 가 같은 칸 충돌 하나에서 남길 쪽 — choice 는 ours(Branch)·theirs(main). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Resolution(String entryKey, String field, String choice) {
    }
}
