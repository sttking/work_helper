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

/**
 * 보고서 화면이 값을 넣어 다시 읽은 dataset 칸의 등록 — 주인(보고서 id, 또는 "d" 를 붙인 초안 id)·사람·dataset 마다 한 행. 행은
 * text_store(CUSTOM_REPORT_DATA_VALUES, "{ownerKey}:{userId}:{datasetIdx}")에 있다. 보고서·초안 삭제와 계정 삭제가 함께 지운다(FK 없음).
 */
@Entity
@Table(name = "quvi_report_value_slot")
@IdClass(ReportValueSlotId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReportValueSlot {

    @Id
    @Column(name = "owner_key", length = 255, nullable = false)
    private String ownerKey;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Id
    @Column(name = "dataset_idx", nullable = false)
    private Integer datasetIdx;

    /** 칸의 행을 낸 정의와 값의 지문. null 이면 늘 낡았다. */
    @Column(name = "src_stamp", length = 64)
    private String srcStamp;
}
