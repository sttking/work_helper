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
 * 공유된 보고서를 남이 열어 그 사람 권한으로 다시 조회한 칸의 등록 — 보고서·사람마다 한 행. 행은 text_store(CUSTOM_REPORT_DATA_VIEWER,
 * "{reportId}:{userId}")에 있다. 보고서 삭제·공유 변경과 계정 삭제가 함께 지운다(FK 없음). {@code writtenAt} 은 UTC 다.
 */
@Entity
@Table(name = "quvi_report_viewer_slot")
@IdClass(ReportViewerSlotId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReportViewerSlot {

    @Id
    @Column(name = "report_id", nullable = false)
    private Long reportId;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    /** 칸의 행을 낸 문장의 지문 — 소유자가 SQL 을 고치면 달라져 칸이 낡은 것이 된다. null 이면 늘 낡았다. */
    @Column(name = "src_stamp", length = 64)
    private String srcStamp;

    @Column(name = "written_at")
    private LocalDateTime writtenAt;

    /** 칸의 행을 낸 실행에 권한 셰이핑이 걸렸다는 고지(JSON 문자열 목록). null 이면 고지가 없다. */
    @Column(name = "access_notices", length = 1000)
    private String accessNotices;
}
