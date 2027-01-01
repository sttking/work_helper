package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 배포에 하나뿐인 비밀 한 칸 — 이름당 한 행이고, 먼저 들어간 값이 이긴다. 기본키 충돌이 이긴 쪽을 가른다.
 */
@Entity
@Table(name = "quvi_deployment_secret")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class DeploymentSecret {

    @Id
    @Column(name = "secret_name", length = 50, nullable = false)
    private String secretName;

    @Column(name = "secret_value", length = 4000, nullable = false)
    private String secretValue;
}
