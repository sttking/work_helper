package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 여러 소스 위에 얹은 큐레이션된 Semantic Layer — version anchor 이자 이름공간 루트. 이 Universe 의 정체는
 * 그것을 이루는 {@link UniverseSource} 행들의 집합이고, 그래서 그 집합은 생성 후 바뀌지 않는다
 * (소스를 늘리는 것은 fork 다).
 *
 * <p>{@code name} 은 그 정체의 일부가 아니라 <b>사람이 읽는 라벨</b>이다 — 운영자가 언제든
 * 바꾸고, 바뀌어도 anchor 도 소스 집합도 그대로다.
 */
@Entity
@Table(name = "quvi_universe")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Universe {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_universe")
    @SequenceGenerator(name = "seq_quvi_universe", sequenceName = "seq_quvi_universe", allocationSize = 50)
    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    /** 계약: {@code null} 이 정상이다 — 이유는 {@link UniverseStatus}. */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20)
    private UniverseStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /**
     * 지난 기동의 seed 맞추기가 본 표준값·코드·main·Branch 의 지문(SHA-256 hex) — 같으면 그 Universe 를 다시 맞추지 않는다. null 이면
     * 다음 기동이 맞춘다.
     *
     * <p>함정: 엔티티로 쓰지 않는다 — 읽기·쓰기 모두 {@code UniverseRepository} 의 문장이다. 엔티티가 이 칸을 쓰면 먼저 읽어 둔 사본이
     * 이름을 바꾸는 순간 그 사이 맞추기가 적은 지문을 옛 값으로 덮는다.
     */
    @Column(name = "seed_boot_stamp", length = 64, insertable = false, updatable = false)
    private String seedBootStamp;

    // quvi_universe.sl_required_approvals 는 column 으로 남아 있지만 읽지 않는다 — 필요한 승인 수는 Universe 설정이
    // 아니라 역할(Approver·Maintainer)이 정한다. 배포된 changeset 은 고치지 않고, 지우는 changeset 은 따로 쓴다.

    @Builder
    public Universe(String name) {
        this.name = name;
    }

    /**
     * 해체 표시를 세운다 — <b>삭제 사슬의 첫 걸음이자 되돌리지 않는 걸음</b>이다. 이 표시가 선 뒤에는
     * 배정·편집·조립이 전원에게 막히므로(그것이 목적이다) 여기서 실패한 해체는 되살리는 것이 아니라
     * 이어서 지운다.
     */
    public void markDeleting() {
        this.status = UniverseStatus.DELETING;
    }

    public boolean isDeleting() {
        return this.status == UniverseStatus.DELETING;
    }

    /**
     * 백그라운드 작업이 쓰기 대상으로 훑어도 되는 Universe 의 id — 해체 중인 Universe 는 뺀다. Universe 를 걸어 도는
     * 스케줄러는 {@code findAll()} 을 직접 훑지 말고 이 길로 고른다: 해체 중인 Universe 에 쓴 행은 이미 지난 단계에 남아
     * 재실행이 끝나도 지워지지 않는다.
     */
    public static List<Long> writableIds(Collection<Universe> universes) {
        return universes.stream().filter(u -> !u.isDeleting()).map(Universe::getUniverseId).toList();
    }

    public void rename(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Universe 이름은 비울 수 없습니다.");
        }
        this.name = name.trim();
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }
}
