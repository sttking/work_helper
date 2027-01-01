package com.daquv.quvi.entity;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * turn 하나의 분석 근거 tag 하나 — 거르는 쪽이 값 하나의 일치로 찾는다. turn 을 지우는 쪽이 함께 지운다(FK 없음).
 *
 * <p>키를 app 이 정하므로 Spring Data 의 기본 판정("id 가 있으면 기존 행")이면 save 가 행마다 merge → SELECT 를
 * 부른다. 그래서 새로 만든 인스턴스는 {@link #isNew()} 가 true 이고, DB 에서 읽히거나 저장된 뒤에는 false 다.
 */
@Entity
@Table(name = "quvi_analysis_evidence_tag")
@IdClass(AnalysisEvidenceTag.PK.class)
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnalysisEvidenceTag implements Persistable<AnalysisEvidenceTag.PK> {

    @Id
    @Column(name = "workflow_id", nullable = false, length = 255)
    private String workflowId;

    @Id
    @Column(name = "tag", nullable = false, length = 200)
    private String tag;

    @Transient
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean fresh = true;

    @Builder
    private AnalysisEvidenceTag(String workflowId, String tag) {
        this.workflowId = workflowId;
        this.tag = tag;
    }

    @Override
    @Transient
    public PK getId() {
        return new PK(workflowId, tag);
    }

    @Override
    @Transient
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        this.fresh = false;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    public static class PK implements Serializable {
        private String workflowId;
        private String tag;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PK)) return false;
            PK pk = (PK) o;
            return Objects.equals(workflowId, pk.workflowId) && Objects.equals(tag, pk.tag);
        }

        @Override
        public int hashCode() {
            return Objects.hash(workflowId, tag);
        }
    }
}
