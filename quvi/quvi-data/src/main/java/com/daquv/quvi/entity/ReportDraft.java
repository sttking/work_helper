package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 저장 전 보고서 초안 하나 — 초안 id 마다 한 행. 기본키가 같은 id 를 처음 쓴 사람 하나를 소유자로 고르고, 정리가 {@code writtenAt}(UTC,
 * 마지막 쓰기)으로 버려진 초안을 고른다. 행·문서는 text_store(CUSTOM_REPORT_DATA_DRAFT)에 있다. 초안을 지우는 쪽이 함께 지운다(FK 없음).
 */
@Entity
@Table(name = "quvi_report_draft")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReportDraft {

    @Id
    @Column(name = "draft_id", length = 255, nullable = false)
    private String draftId;

    /** null 이면 아직 누구의 것도 아니다 — 처음 소유자를 적는 쓰기가 가져간다. */
    @Column(name = "owner_user_id", length = 100)
    private String ownerUserId;

    @Column(name = "written_at", nullable = false)
    private LocalDateTime writtenAt;
}
