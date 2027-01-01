package com.daquv.quviagent.group;

import java.time.LocalDateTime;

import com.daquv.quviagent.support.Ids;
import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Group 한 줄. 지우면 {@code deletedAt} 이 채워지고 줄은 남는다 — 첫 기동이 어느 Universe 를 위해 만들었는지({@code madeForUniverseId})를
 * 기억해, 이름이 바뀌었거나 지운 Group 을 다시 만들지 않게.
 */
@Entity
@Table(name = "quring_group")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class QuringGroup extends InsertedRow<Long> {

    @Id
    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Column(name = "group_nm", length = 255, nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_cd", length = 20, nullable = false)
    private GroupSource source;

    @Column(name = "idp_key", length = 255)
    private String idpKey;

    // null 이면 SCIM 이 민 적 없다 — 클레임이 만든 IdP group 이거나 quring group 이다.
    @Enumerated(EnumType.STRING)
    @Column(name = "scim_key_cd", length = 20)
    private ScimKey scimKey;

    @Column(name = "made_for_universe_id")
    private Long madeForUniverseId;

    @Column(name = "join_condition", length = 4000)
    private String joinCondition;

    @Column(name = "created_by", length = 100, nullable = false)
    private String createdBy;

    // UTC 벽시계 — 접속의 jdbc time_zone 이 UTC 로 고정돼 JVM 시간대와 무관하다.
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_by", length = 100, nullable = false)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @Builder
    QuringGroup(String name, GroupSource source, String idpKey, ScimKey scimKey, Long madeForUniverseId,
                  String joinCondition, String by, LocalDateTime at) {
        this.groupId = Ids.newLong();
        this.name = name;
        this.source = source;
        this.idpKey = source == GroupSource.IDP ? idpKey : null;
        this.scimKey = source == GroupSource.IDP ? scimKey : null;
        this.madeForUniverseId = madeForUniverseId;
        this.joinCondition = source == GroupSource.QURING ? joinCondition : null;
        this.createdBy = by;
        this.createdAt = at;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    @Override
    public Long getId() {
        return groupId;
    }

    public boolean isQuring() {
        return source == GroupSource.QURING;
    }

    /** 이 Group 의 출처가 넣은 구성원 줄인가 — quring group 은 직접 넣은 줄, IdP group 은 IdP 가 넣은 줄만 센다. */
    boolean counts(MemberSource member) {
        return switch (source) {
            case QURING -> member == MemberSource.DIRECT;
            case IDP -> member == MemberSource.SCIM || member == MemberSource.CLAIM;
            case UNREAD -> false;
        };
    }

    /**
     * 구성원일 수 있는 줄인가 — 이 버전이 모르는 출처도 넣는다. 좁히는 것에만 쓴다: 닿는 Universe 와 여는 서버는 {@link #counts} 로 세야
     * 모르는 줄이 무엇을 열지 않는다.
     */
    boolean mayCount(MemberSource member) {
        return counts(member) || source == GroupSource.UNREAD || member == MemberSource.UNREAD;
    }

    boolean isIdp() {
        return source == GroupSource.IDP;
    }

    void rename(String name, String by, LocalDateTime at) {
        this.name = name;
        touched(by, at);
    }

    /** SCIM 이 그 Group 을 이 값으로 민다 — IdP group 만. 클레임이 만든 Group 을 SCIM 이 가져갈 때도 이것이다. */
    void pushedAs(String idpKey, ScimKey scimKey, String by, LocalDateTime at) {
        this.idpKey = idpKey;
        this.scimKey = scimKey;
        touched(by, at);
    }

    void changeJoinCondition(String condition, String by, LocalDateTime at) {
        this.joinCondition = condition;
        touched(by, at);
    }

    void markDeleted(String by, LocalDateTime at) {
        this.deletedAt = at;
        touched(by, at);
    }

    private void touched(String by, LocalDateTime at) {
        this.updatedBy = by;
        this.updatedAt = at;
    }
}
