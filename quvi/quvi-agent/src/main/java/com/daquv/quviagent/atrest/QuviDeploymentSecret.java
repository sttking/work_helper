package com.daquv.quviagent.atrest;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** quvi-data 의 배포 비밀 한 칸 — quring 은 복구 코드 키만 읽고, 쓰지 않는다. */
@Entity
@Immutable
@Table(name = "quvi_deployment_secret")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuviDeploymentSecret {

    @Id
    @Column(name = "secret_name", length = 50, nullable = false)
    private String secretName;

    @Column(name = "secret_value", length = 4000, nullable = false)
    private String secretValue;
}
