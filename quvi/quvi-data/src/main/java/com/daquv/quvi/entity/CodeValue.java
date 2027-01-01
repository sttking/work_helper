package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "quvi_code_value")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class CodeValue {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_code_value")
    @SequenceGenerator(name = "seq_quvi_code_value", sequenceName = "seq_quvi_code_value", allocationSize = 50)
    private Long id;

    @Column(name = "code_mapping_id", nullable = false)
    private Long codeMappingId;

    @Column(name = "name", nullable = false, length = 500)
    private String name;

    @Column(name = "code_value", nullable = false, length = 500)
    private String codeValue;

    @Column(name = "source", length = 20)
    @Builder.Default
    private String source = "manual";

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    public void update(String name, String codeValue, String source) {
        if (name != null) this.name = name;
        if (codeValue != null) this.codeValue = codeValue;
        if (source != null) this.source = source;
    }
}
