package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 사람별 Session 그룹 한 줄. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_session_group")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
class QuringSessionGroup {

    @Id
    @Column(name = "group_id", length = 255, nullable = false)
    private String groupId;

    @Column(name = "member_id", length = 255, nullable = false)
    private String memberId;

    @Column(name = "name", length = 80, nullable = false)
    private String name;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
