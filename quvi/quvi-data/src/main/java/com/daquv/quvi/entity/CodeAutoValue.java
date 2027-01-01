package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** 수집이 읽어 온 (이름, 코드값) 하나 — {@link CodeCollection} 에 매달린다. */
@Entity
@Table(name = "quvi_code_auto_value")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CodeAutoValue {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_code_auto_value")
    @SequenceGenerator(name = "seq_quvi_code_auto_value", sequenceName = "seq_quvi_code_auto_value", allocationSize = 50)
    private Long id;

    @Column(name = "collection_id", nullable = false)
    private Long collectionId;

    @Column(name = "name", nullable = false, length = 500)
    private String name;

    @Column(name = "code_value", nullable = false, length = 500)
    private String codeValue;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) this.createdAt = LocalDateTime.now();
    }
}
