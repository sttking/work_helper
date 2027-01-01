package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;


@Entity
@Table(name = "quvi_layer_version",
        uniqueConstraints = @UniqueConstraint(
                name = LayerVersion.NUMBER_CONSTRAINT,
                columnNames = {"universe_id", "branch_name", "version"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LayerVersion {

    /** (Universe, Branch 이름, 번호) 고유성 — 같은 이름을 동시에 advance·생성한 둘 중 늦은 쪽이 여기 걸린다. */
    public static final String NUMBER_CONSTRAINT = "uq_quvi_layer_version_universe_id_branch_name_version";

    public static final String MAIN_BRANCH_NAME = "main";

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_layer_version")
    @SequenceGenerator(name = "seq_quvi_layer_version", sequenceName = "seq_quvi_layer_version", allocationSize = 1)
    @Column(name = "version_id", nullable = false)
    private Long versionId;

    /**
     * 계약: null 금지. 이 값이 anchor 라 비면 조회가 실패가 아니라 <b>빈 결과</b>가 된다
     * ({@code WHERE universe_id = NULL}). DB 는 이미 NOT NULL 이고, 이 선언은 엔티티에서
     * 스키마를 만드는 테스트가 그 함정을 조용히 통과하지 못하게 막는다.
     */
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "version", nullable = false)
    private Integer version;

    @Column(name = "message", length = 1000)
    private String message;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "branch_name", length = 200, nullable = false)
    private String branchName;

    /**
     * 계약: 이 version 의 데이터를 물려준 version — branch 면 fork(rebase 했으면 그 뒤) 한 commit, merge 로 생긴 main
     * commit 이면 그 branch(닫힌 채 남아 PR 기록을 든다), 그 밖의 전진(seed 등)이면 직전 main, revert 면 되돌린 대상
     * commit. 첫 main commit 은 비어 있다. test 결과의 baseline 이 이 사슬을 거슬러 오르므로 비우면 거기서 끊긴다.
     */
    @Column(name = "source_version_id")
    private Long sourceVersionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private LayerVersionStatus status;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Column(name = "merged_at")
    private LocalDateTime mergedAt;

    @Column(name = "merged_by", length = 100)
    private String mergedBy;

    @Column(name = "pr_title", length = 500)
    private String prTitle;

    @Column(name = "pr_description", length = 2000)
    private String prDescription;

    @Column(name = "pr_created_at")
    private LocalDateTime prCreatedAt;

    /**
     * PR 을 연 사람. {@code createdBy}(branch 를 만든 사람)·그 branch 에 쓴 사람과 함께 그 PR 의 제안자다 — 제안자는
     * 자기 PR 을 승인하지도 merge 하지도 못한다. 취소하면 빈다.
     */
    @Column(name = "pr_opened_by", length = 100)
    private String prOpenedBy;

    /** branch 에 마지막으로 쓴 시각 — 쓰기 게이트와 rebase 가 찍는다. 비어 있으면 만든 시각으로 본다({@link #lastActivityAt}). */
    @Column(name = "last_modified_at")
    private LocalDateTime lastModifiedAt;

    /** 닫힌 때·닫은 사람. 이 칸이 생기기 전에 닫힌 branch 는 비어 있다. 다시 열면 빈다. */
    @Column(name = "closed_at")
    private LocalDateTime closedAt;

    @Column(name = "closed_by", length = 100)
    private String closedBy;

    /** Auto-close Rule 이 닫았으면 그때의 규칙 일수, 사람이 닫았으면 비어 있다. */
    @Column(name = "closed_idle_days")
    private Integer closedIdleDays;

    /**
     * 이 version 의 설정(LLM·agent·채점 기본값) — 정한 항목만 담은 JSON. 읽고 쓰는 것은 VersionSettingService 뿐이다.
     *
     * <p>함정: 엔티티로 쓰지 않는다 — 읽기·쓰기 모두 {@code LayerVersionRepository} 의 문장이다. 엔티티가 이 칸을 쓰면 먼저 읽어 둔
     * 사본이 다른 칸(상태·merge 기록)을 저장하는 순간 그 사이 쓴 설정을 옛 값으로 덮는다.
     */
    @Column(name = "settings", length = 4000, insertable = false, updatable = false)
    private String settings;

    @Builder
    public LayerVersion(Long universeId, Integer version, String message,
                        String branchName, Long sourceVersionId, LayerVersionStatus status, String createdBy) {
        this.universeId = universeId;
        this.version = version;
        this.message = message;
        this.branchName = branchName;
        this.sourceVersionId = sourceVersionId;
        this.status = status;
        this.createdBy = createdBy;
    }

    public void markMerged(String mergedBy) {
        this.status = LayerVersionStatus.MERGED;
        this.mergedAt = LocalDateTime.now();
        this.mergedBy = mergedBy;
    }

    public void close(String closedBy) {
        this.status = LayerVersionStatus.CLOSED;
        this.closedAt = LocalDateTime.now();
        this.closedBy = closedBy;
        this.closedIdleDays = null;
    }

    /** 닫힌 branch 를 다시 연다. 방금 연 것이 곧바로 방치로 판정돼 다시 닫히지 않게 쓴 시각을 지금으로 민다. */
    public void reopen() {
        this.status = LayerVersionStatus.ACTIVE;
        this.lastModifiedAt = LocalDateTime.now();
        this.closedAt = null;
        this.closedBy = null;
        this.closedIdleDays = null;
    }

    /** 방치 판정이 보는 시각 — 마지막으로 쓴 시각, 한 번도 찍힌 적이 없으면 만든 시각. */
    public LocalDateTime lastActivityAt() {
        return lastModifiedAt != null ? lastModifiedAt : createdAt;
    }

    public void openPullRequest(String title, String description, String openedBy, LocalDateTime openedAt) {
        this.status = LayerVersionStatus.PR_OPEN;
        this.prTitle = title;
        this.prDescription = description;
        this.prCreatedAt = openedAt;
        this.prOpenedBy = openedBy;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
