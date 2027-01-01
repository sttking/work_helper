package com.daquv.quvi.entity;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 등록된 custom context 한 건 — 질의 시점에 node 프롬프트로 실린다. 축은 둘이다:
 * 소유({@link AgentCustomContextOwnerType})가 정책을, kind({@link AgentCustomContextKind})가
 * 로드 시점을 정한다.
 *
 * <p>{@code title} 이 유일한 이름이다 — 화면에 보이고, 발동 판정의 라벨이다. <b>프롬프트 주입
 * 블록에는 실리지 않는다</b>: 관리용 라벨이지 모델에게 주는 지시가 아니다.
 * 소유자 안에서 유일하며, 프롬프트 안전 문자만 담는다({@code AgentCustomContextService} 가 정규화한다).
 * 관측 기록의 안정 참조는 {@code id} 다.
 *
 * <p>본문({@code body})은 이 행에 없다 — text_store 에 산다. {@link #body} 는 조립 시점에 채워지는
 * 운반 필드이고, 영속 대상이 아니다.
 *
 * <p>{@code ownerType=UNIVERSE} 인 행은 {@link #versionId} 가 가리키는 version 에 속한다 — Branch 에서
 * 고친 항목은 그 Branch versionId 를 가진 <b>다른 행</b>이지 같은 행의 오버레이가 아니다.
 */
@Entity
@Table(name = "quvi_agent_custom_context")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AgentCustomContext {

    /**
     * ⛔ 시퀀스 이름은 테이블 개명(v2.7.9)을 따라가지 <b>않는다</b> — 옛 {@code agent_context} 다.
     * Liquibase 의 시퀀스 rename 이 vendor 마다 갈려 옮기지 못했다(그 changeset 에 근거가 있다).
     * 이름을 맞추면 부팅이 "시퀀스 없음"으로 죽는다.
     */
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_agent_context")
    @SequenceGenerator(name = "seq_quvi_agent_context",
            sequenceName = "seq_quvi_agent_context", allocationSize = 50)
    private Long id;

    /**
     * 이 항목이 속한 LayerVersion.
     *
     * <p><b>계약 — {@code ownerType=UNIVERSE} 이면 non-null, {@code USER} 면 null 이다.</b> universe
     * 소유는 Universe 의 것이라 version 축에 살고, 개인 소유는 사용자에 매달려 있어 축이 필요 없다. 이
     * 대응은 app 이 지킨다(DB CHECK 아님) — {@code AgentCustomContextService} 를 우회해 쓰지 말 것.
     */
    @Column(name = "version_id")
    private Long versionId;

    @Column(name = "owner_type", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private AgentCustomContextOwnerType ownerType;

    @Column(name = "owner_key", nullable = false, length = 100)
    private String ownerKey;

    @Column(name = "kind", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private AgentCustomContextKind kind;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    /** "언제 적용할까요" — skill 의 발동 판정에 쓰이는 유일한 입력. memory 면 비어 있다. */
    @Column(name = "description", length = 4000)
    private String description;

    @Column(name = "priority", nullable = false)
    private Integer priority = 0;

    @Column(name = "status", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    private AgentCustomContextStatus status = AgentCustomContextStatus.ACTIVE;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    // 개인 소유의 실릴 agent·node 의 저장 형태(CustomContextAgentTypes·CustomContextNodes). universe 소유는 version 의
    // 배선에 두고 여기는 비어 있다 — 읽고 쓰는 것은 CustomContextScopes 뿐이다.
    // 함정: 쓰기는 AgentCustomContextRepository#place 의 문장이다 — 엔티티가 이 칸을 쓰면 먼저 읽어 둔 사본이 제목·상태를 저장하는
    // 순간 그 사이 바꾼 실릴 자리를 옛 값으로 덮는다.
    @Column(name = "agent_types", length = 100, insertable = false, updatable = false)
    private String storedAgentTypes;

    @Column(name = "nodes", length = 1000, insertable = false, updatable = false)
    private String storedNodes;

    @Transient
    private String body;

    /** 이 항목이 실릴 agent — 조립 시점에 채워지는 운반 필드다. */
    @Transient
    private Set<AgentType> agentTypes;

    /** 이 항목이 실릴 node — 등록·수정은 하나 이상을 요구하고, 옛 빈 값은 기동 이행이 채운다. 비면 어디에도 실리지 않는다. 운반 필드다. */
    @Transient
    private Set<NodeType> nodes;

    /** 이 항목을 켜면서 꺼진 다른 memory 의 이름 — 등록 응답이 화면에 그것을 말하게 하는 운반 필드다. */
    @Transient
    private List<String> deselectedByThis;

    @Builder
    public AgentCustomContext(Long id, Long versionId, AgentCustomContextOwnerType ownerType, String ownerKey,
                              AgentCustomContextKind kind, String title, String description, Integer priority,
                              AgentCustomContextStatus status, String createdBy,
                              LocalDateTime createdAt, LocalDateTime updatedAt) {
        this.id = id;
        this.versionId = versionId;
        this.ownerType = ownerType;
        this.ownerKey = ownerKey;
        this.kind = kind;
        this.title = title;
        this.description = description;
        this.priority = priority != null ? priority : 0;
        this.status = status != null ? status : AgentCustomContextStatus.ACTIVE;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public void setDeselectedByThis(List<String> deselectedByThis) {
        this.deselectedByThis = deselectedByThis;
    }

    public void update(String title, String description, Integer priority) {
        this.title = title;
        this.description = description;
        if (priority != null) this.priority = priority;
    }

    public void deactivate() {
        this.status = AgentCustomContextStatus.DEACTIVE;
    }

    public void reactivate() {
        this.status = AgentCustomContextStatus.ACTIVE;
    }

    public void setActive(boolean active) {
        this.status = active ? AgentCustomContextStatus.ACTIVE : AgentCustomContextStatus.DEACTIVE;
    }

    public boolean isActive() {
        return AgentCustomContextStatus.ACTIVE == this.status;
    }

    public void setBody(String body) {
        this.body = body;
    }

    public void setAgentTypes(Set<AgentType> agentTypes) {
        this.agentTypes = agentTypes;
    }

    public void setNodes(Set<NodeType> nodes) {
        this.nodes = nodes;
    }

    /** 읽어 둔 사본만 맞춘다 — DB 에는 {@code AgentCustomContextRepository#place} 가 쓴다. */
    public void place(String storedAgentTypes, String storedNodes) {
        this.storedAgentTypes = storedAgentTypes;
        this.storedNodes = storedNodes;
    }

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (this.createdAt == null) this.createdAt = now;
        if (this.updatedAt == null) this.updatedAt = now;
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
