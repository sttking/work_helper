package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 끝난 기동 보정 하나 — 행이 있으면 그 보정은 다시 돌지 않는다. 이름이 기본키라 한 번만 선다.
 */
@Entity
@Table(name = "quvi_startup_correction")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class StartupCorrection {

    @Id
    @Column(name = "correction_name", length = 100, nullable = false)
    private String correctionName;

    @Column(name = "done_at", nullable = false)
    private LocalDateTime doneAt;
}
