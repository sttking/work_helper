package com.daquv.quviagent.sandbox;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 대화 하나의 컨테이너 한 줄 — 만든 인스턴스·이미지·상태·쓰임의 시각. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_sandbox")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
class QuringSandbox {

    @Id
    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    @Column(name = "instance_id", length = 64, nullable = false)
    private String instanceId;

    @Column(name = "container_name", length = 128, nullable = false)
    private String containerName;

    @Column(name = "image", length = 255, nullable = false)
    private String image;

    @Column(name = "state", length = 16, nullable = false)
    @StoredCodes(value = {"RUNNING", "STOPPED", "DISCARDING"},
            unread = "이 버전의 정리는 건드리지 않고, 다음 명령도 상태를 덮지 않는다")
    private String state;

    @Column(name = "last_used_at", nullable = false)
    private LocalDateTime lastUsedAt;

    @Column(name = "stopped_at")
    private LocalDateTime stoppedAt;
}
