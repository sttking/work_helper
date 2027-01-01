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
 * Prospector 가 그 Universe 에서 이 사람의 turn 을 어디까지 읽었나 — Universe·사람마다 한 행. Universe 해체와 계정 삭제가 함께
 * 지운다.
 */
@Entity
@Table(name = "quvi_prospector_watermark")
@IdClass(ProspectorWatermarkId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProspectorWatermark {

    @Id
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "read_at", nullable = false)
    private LocalDateTime readAt;
}
