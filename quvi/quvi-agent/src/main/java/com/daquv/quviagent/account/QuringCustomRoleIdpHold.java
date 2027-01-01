package com.daquv.quviagent.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.daquv.quviagent.support.InsertedRow;

/**
 * quvi 의 Custom Role 소유 줄 하나를 IdP 로그인이 주었다는 표시 — 그 사람의 다음 IdP 로그인이 갈아 끼우는 것은 이 표시가 있는 줄뿐이다.
 *
 * <p>트랩: 표시는 소유 줄의 id 에 붙는다. (역할, 사람)에 붙이면 quvi 의 화면이 지웠다 다시 준 소유가 IdP 의 것으로 읽혀 다음 IdP
 * 로그인에서 빠진다 — 줄 id 는 sequence 라 다시 쓰이지 않는다.
 */
@Entity
@Table(name = "quring_custom_role_idp_hold")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringCustomRoleIdpHold extends InsertedRow<Long> {

    @Id
    @Column(name = "custom_role_member_id", nullable = false)
    private Long customRoleMemberId;

    @Column(name = "custom_role_id", nullable = false)
    private Long customRoleId;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    QuringCustomRoleIdpHold(QuringCustomRoleMember member) {
        this.customRoleMemberId = member.getCustomRoleMemberId();
        this.customRoleId = member.getCustomRoleId();
        this.userId = member.getUserId();
    }

    @Override
    public Long getId() {
        return customRoleMemberId;
    }
}
