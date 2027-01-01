package com.daquv.quvi.dto.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;

import java.time.LocalDateTime;
import java.util.List;

/**
 * main 이력의 한 줄 — commit 과, 그 commit 이 어느 PR 에서 왔는지. {@code provenance} 는 merge 로 생긴 commit
 * 에만 있고, 그 branch 행이 지워졌으면 비어 있다(기록은 Audit Log 에 남는다).
 */
public record MainCommitView(Long versionId, Integer version, String message, LocalDateTime createdAt,
                             String createdBy, LayerVersionStatus status, Long sourceVersionId,
                             Provenance provenance) {

    /** 이 commit 을 만든 PR — 제안자(branch 를 만든 사람·그 branch 에 쓴 사람·PR 을 연 사람)와 마지막 판정들과 merge 한 사람. */
    public record Provenance(Long branchVersionId, String branchName, String prTitle, List<String> proposers,
                             List<ReviewView> reviews, String mergedBy, LocalDateTime mergedAt) {
    }

    public static MainCommitView of(LayerVersion commit, Provenance provenance) {
        return new MainCommitView(commit.getVersionId(), commit.getVersion(), commit.getMessage(),
                commit.getCreatedAt(), commit.getCreatedBy(), commit.getStatus(), commit.getSourceVersionId(),
                provenance);
    }
}
