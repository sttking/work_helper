package com.daquv.quviagent.customcontext;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;
import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 사람 소유 memory·skill 한 건 — quvi-data 의 custom context 표의 USER 줄 그 자체다(owner_key 가 계정 id, version 없음). 이 줄을
 * 쓰는 서버는 quring 하나이고, quvi-data 는 읽기와 기동 이행만 한다. 본문은 quvi-data 의 긴 글 표에
 * 있다({@link QuviTexts}).
 *
 * <p>함정: 이 표의 칸·sequence 는 quvi-data 의 schema 가 만들고 고친다 — 이 엔티티는 quvi-data 의 {@code AgentCustomContext} 와 같은 칸을
 * 같은 방식으로 쓴다. id 의 sequence 는 quvi-data 와 같은 이름·같은 {@code allocationSize} 여야 두 앱이 받는 번호 묶음이 겹치지 않는다.
 */
@Entity
@Table(name = "quvi_agent_custom_context")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class PersonCustomContext {

    static final String USER = "USER";
    static final String ACTIVE = "ACTIVE";
    static final String DEACTIVE = "DEACTIVE";

    // ⛔ 이름은 quvi-data 의 옛 표 이름 그대로다(quvi-data 가 sequence 를 옮기지 못했다). quvi-data 는 increment 50 의 pooled 로 받는다.
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_agent_context")
    @SequenceGenerator(name = "seq_quvi_agent_context", sequenceName = "seq_quvi_agent_context", allocationSize = 50)
    @Column(name = "id", nullable = false)
    private Long id;

    // 사람 소유는 늘 null — quvi-data 가 version 축 밖의 줄을 이것으로 가른다.
    @Column(name = "version_id")
    private Long versionId;

    @Column(name = "owner_type", length = 20, nullable = false)
    @StoredCodes(value = {"USER"},
            unread = "찾지 않는 줄이라 턴에 실리지 않는다")
    private String ownerType;

    @Column(name = "owner_key", length = 100, nullable = false)
    private String ownerKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", length = 20, nullable = false)
    private CustomContextKind kind;

    @Column(name = "title", length = 200, nullable = false)
    private String title;

    /** skill 의 적용 조건 — memory 면 null. */
    @Column(name = "description", length = 4000)
    private String description;

    @Column(name = "priority", nullable = false)
    private Integer priority;

    @Column(name = "status", length = 20, nullable = false)
    @StoredCodes(value = {"ACTIVE", "DEACTIVE"},
            unread = "꺼진 것으로 읽는다")
    private String status;

    @Column(name = "created_by", length = 100)
    private String createdBy;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    // 함정: 고치기는 PersonCustomContextRepository#place 의 문장이다(quvi-data 와 같다) — 엔티티가 이 칸을 고쳐 쓰면, 먼저 읽어 둔 줄의
    // 제목·상태를 저장하는 순간 그 사이 다른 요청이 바꾼 실릴 자리를 옛 값으로 덮는다. 새 줄의 INSERT 만 엔티티가 쓴다.
    @Column(name = "agent_types", length = 100, updatable = false)
    private String agentTypes;

    @Column(name = "nodes", length = 1000, updatable = false)
    private String nodes;

    @Builder
    PersonCustomContext(String ownerKey, CustomContextKind kind, String title, String description, Integer priority,
                        boolean on, String createdBy, String agentTypes, String nodes, LocalDateTime at) {
        this.ownerType = USER;
        this.ownerKey = ownerKey;
        this.kind = kind;
        this.title = title;
        this.description = kind == CustomContextKind.SKILL ? description : null;
        this.priority = priority == null ? 0 : priority;
        this.status = on ? ACTIVE : DEACTIVE;
        this.createdBy = createdBy;
        this.agentTypes = agentTypes;
        this.nodes = nodes;
        this.createdAt = at;
        this.updatedAt = at;
    }

    boolean isOn() {
        return ACTIVE.equals(status);
    }

    int priorityOrZero() {
        return priority == null ? 0 : priority;
    }

    void edit(String title, String description, Integer priority, LocalDateTime at) {
        this.title = title;
        this.description = kind == CustomContextKind.SKILL ? description : null;
        if (priority != null) {
            this.priority = priority;
        }
        this.updatedAt = at;
    }

    void turn(boolean on, LocalDateTime at) {
        this.status = on ? ACTIVE : DEACTIVE;
        this.updatedAt = at;
    }

    void touch(LocalDateTime at) {
        this.updatedAt = at;
    }

    /** 메모리 위의 값만 맞춘다 — DB 에는 {@link PersonCustomContextRepository#place} 가 쓴다. */
    void place(String agentTypes, String nodes) {
        this.agentTypes = agentTypes;
        this.nodes = nodes;
    }
}
