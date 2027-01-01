package com.daquv.quviagent.group;

import java.io.Serializable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Signup Code 가 싣는 quring group 한 줄 — 그 코드로 선 계정은 이 Group 의 직접 구성원이 된다. */
@Entity
@Table(name = "quring_signup_code_group")
@IdClass(QuringSignupCodeGroup.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSignupCodeGroup {

    @Id
    @Column(name = "signup_code_id", nullable = false)
    private Long signupCodeId;

    @Id
    @Column(name = "group_id", nullable = false)
    private Long groupId;

    QuringSignupCodeGroup(Long signupCodeId, Long groupId) {
        this.signupCodeId = signupCodeId;
        this.groupId = groupId;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long signupCodeId;
        private Long groupId;
    }
}
