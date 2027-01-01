package com.daquv.quviagent.coordination;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.JavaType;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.daquv.quviagent.storedtime.DatabaseClock;

/**
 * 살아 있는 agent 프로세스 한 줄. 시각은 DB 가 적는다 — 이 엔티티로 쓰지 않고 저장소의 문장이 쓴다.
 */
@Entity
@Table(name = "quring_instance")
@IdClass(QuringInstanceId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringInstance {

    @Id
    @Column(name = "instance_id", length = 64, nullable = false)
    private String instanceId;

    @Id
    @Column(name = "boot_id", length = 64, nullable = false)
    private String bootId;

    @Column(name = "started_at", nullable = false)
    @JavaType(DatabaseClock.class)
    private LocalDateTime startedAt;

    @Column(name = "seen_at", nullable = false)
    @JavaType(DatabaseClock.class)
    private LocalDateTime seenAt;

    /** 다른 인스턴스가 이 프로세스의 API 를 부르는 주소. 인스턴스가 하나인 배포는 비어 있다. */
    @Column(name = "address", length = 255)
    private String address;
}
