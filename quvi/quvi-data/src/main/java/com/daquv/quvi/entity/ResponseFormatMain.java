package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "quvi_response_format_main")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ResponseFormatMain {

    /** description·schema 칼럼 폭 — 쓰는 쪽이 이 폭을 넘는 본문을 DB 까지 보내지 않는다. */
    public static final int TEXT_MAX_LENGTH = 4000;

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_response_format_main")
    @SequenceGenerator(name = "seq_quvi_response_format_main", sequenceName = "seq_quvi_response_format_main", allocationSize = 50)
    private Long id;

    /**
     * 이 행이 속한 LayerVersion — Universe 는 여기서 유도된다. branch 는 자기 versionId 를
     * 가진 행일 뿐이고 별도 오버레이 표는 없다.
     */
    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "format_name", nullable = false, length = 100)
    private String formatName;

    @Column(name = "description", length = TEXT_MAX_LENGTH)
    private String description;

    @Column(name = "schema", length = TEXT_MAX_LENGTH)
    private String schema;

    @Column(name = "status", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private PromptStatus status = PromptStatus.ACTIVE;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public void deactivate() {
        this.status = PromptStatus.DEACTIVE;
        this.updatedAt = LocalDateTime.now();
    }

    public void reactivate() {
        this.status = PromptStatus.ACTIVE;
        this.updatedAt = LocalDateTime.now();
    }

    public boolean isActive() {
        return PromptStatus.ACTIVE == this.status;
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
