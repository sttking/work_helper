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
 * 한 사람의 Data Endpoint 도구 이름 하나가 어느 Saved SQL 행의 것인가 — 기본키(사람, 이름)가 동시에 같은 이름을 고른 등록 중 먼저 든
 * 하나만 받는다. 이름 자체는 그 행의 {@code tool_name} 이 읽히는 값이고 이 행은 선점이다. Saved SQL 행을 지우는 쪽이 함께 지운다(FK
 * 없음).
 */
@Entity
@Table(name = "quvi_data_endpoint_tool_name")
@IdClass(DataEndpointToolNameId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class DataEndpointToolName {

    @Id
    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Id
    @Column(name = "tool_name", length = 64, nullable = false)
    private String toolName;

    @Column(name = "bookmark_id", nullable = false)
    private Long bookmarkId;
}
