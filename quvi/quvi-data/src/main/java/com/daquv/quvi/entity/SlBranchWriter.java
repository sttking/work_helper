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
 * Semantic Layer branch 에 쓴 사람 중 만든 사람이 아닌 이 — PR 의 제안자에 든다. 행이 있으면 그 사람은 그 branch 에 썼다.
 * 기본키 충돌로 한 번만 선다. 행은 version 삭제가 함께 지운다.
 */
@Entity
@Table(name = "quvi_sl_branch_writer")
@IdClass(SlBranchWriterId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SlBranchWriter {

    @Id
    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "first_write_at", nullable = false)
    private LocalDateTime firstWriteAt;
}
