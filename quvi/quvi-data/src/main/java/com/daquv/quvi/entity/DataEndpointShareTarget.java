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

import java.time.LocalDateTime;

/**
 * Data Endpoint 지정 공유의 받는 사람 하나 — endpoint(그 Saved SQL 행)·계정마다 한 행. {@code sharedAt} 이 받는 사람의 tools/list 에서
 * 그 도구가 서는 순서다. endpoint 를 지우는 쪽과 계정 삭제가 지운다(FK 없음).
 */
@Entity
@Table(name = "quvi_data_endpoint_share_target")
@IdClass(DataEndpointShareTargetId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class DataEndpointShareTarget {

    @Id
    @Column(name = "bookmark_id", nullable = false)
    private Long bookmarkId;

    @Id
    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Column(name = "shared_at", nullable = false)
    private LocalDateTime sharedAt;
}
