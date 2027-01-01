package com.daquv.quviagent.apps;

import java.time.LocalDateTime;

import com.daquv.quviagent.storedvalue.StoredCodes;

import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 앱 한 줄 — 이름표와 지금 가리키는 번들의 해시. 지워진 앱은 {@code deletedAt} 이 있고 줄은 남는다. */
@Entity
@Table(name = "quring_app")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringApp implements Persistable<String> {

    @Id
    @Column(name = "app_id", length = 64, nullable = false)
    private String appId;

    @Column(name = "name", length = 255, nullable = false)
    private String name;

    @Column(name = "icon", length = 64)
    private String icon;

    @Column(name = "rail", length = 64)
    private String rail;

    @Column(name = "owned_by", length = 16, nullable = false)
    @StoredCodes(value = {"deployment", "person"},
            unread = "사람의 앱도 배포의 앱도 아니다")
    private String ownedBy;

    @Column(name = "install_path", length = 16, nullable = false)
    private String installPath;

    @Column(name = "needs", length = 1000)
    private String needs;

    @Column(name = "bundle_hash", length = 64, nullable = false)
    private String bundleHash;

    // 두 칸은 함께 있거나 함께 없다 — 없으면 제품이 싣거나 조직이 올린 앱이다.
    @Column(name = "owner_user_id", length = 255)
    private String ownerUserId;

    @Column(name = "visibility", length = 16)
    @StoredCodes(value = {"PERSONAL", "USERS", "GROUPS", "ALL"},
            unread = "공유되지 않은 것으로 읽는다")
    private String visibility;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    // 새 줄은 항상 INSERT 다 — merge 면 먼저 쓴 다른 인스턴스의 줄을 키 위반 없이 덮어써 둘 다 이겼다고 믿는다.
    @Transient
    @Getter(AccessLevel.NONE)
    private boolean fresh = true;

    @Override
    public String getId() {
        return appId;
    }

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        fresh = false;
    }

    @Builder
    QuringApp(String appId, String name, String icon, String rail, String ownedBy, String installPath,
                String needs, String bundleHash, String ownerUserId, String visibility,
                LocalDateTime createdAt, LocalDateTime updatedAt) {
        this.appId = appId;
        this.name = name;
        this.icon = icon;
        this.rail = rail;
        this.ownedBy = ownedBy;
        this.installPath = installPath;
        this.needs = needs;
        this.bundleHash = bundleHash;
        this.ownerUserId = ownerUserId;
        this.visibility = visibility;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }
}
