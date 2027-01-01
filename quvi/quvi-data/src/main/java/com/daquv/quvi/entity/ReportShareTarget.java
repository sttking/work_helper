package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 지정 공유({@code ReportVisibility.USERS})의 받는 사람 하나 — 보고서·계정마다 한 행. {@code sortOrder} 가 받는 사람을 고른 순서다.
 * 보고서 삭제·공유 변경과 계정 삭제가 지운다(FK 없음).
 */
@Entity
@Table(name = "quvi_report_share_target")
@IdClass(ReportShareTargetId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class ReportShareTarget {

    @Id
    @Column(name = "report_id", nullable = false)
    private Long reportId;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder;
}
