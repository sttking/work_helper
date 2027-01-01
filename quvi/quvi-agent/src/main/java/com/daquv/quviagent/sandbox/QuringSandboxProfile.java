package com.daquv.quviagent.sandbox;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 샌드박스 프로필 한 줄 — 이름·이미지. 환경변수는 {@link QuringSandboxProfileEnv} 에 있다. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_sandbox_profile")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSandboxProfile {

    @Id
    @Column(name = "profile_id", length = 36, nullable = false)
    private String profileId;

    @Column(name = "profile_nm", length = 100, nullable = false)
    private String profileName;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "image", length = 255, nullable = false)
    private String image;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Builder
    QuringSandboxProfile(String profileId, String profileName, String description, String image, String createdBy,
                         LocalDateTime createdAt) {
        this.profileId = profileId;
        this.profileName = profileName;
        this.description = description;
        this.image = image;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.updatedBy = createdBy;
        this.updatedAt = createdAt;
    }

    void change(String name, String description, String image, String by, LocalDateTime at) {
        this.profileName = name;
        this.description = description;
        this.image = image;
        this.updatedBy = by;
        this.updatedAt = at;
    }
}
