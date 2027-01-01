package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 사람이 그 Universe 에서 agent 로 마지막에 고른 Branch 와 마지막 agent 활동 시각 — 사람·Universe 마다 한 행. 만료는 읽는
 * 쪽이 {@code touchedAt} 으로 판정한다. 계정 삭제가 함께 지운다.
 */
@Entity
@Table(name = "quvi_quvibot_branch_pointer")
@IdClass(QuviBotBranchPointerId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QuviBotBranchPointer {

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "touched_at", nullable = false)
    private LocalDateTime touchedAt;
}
