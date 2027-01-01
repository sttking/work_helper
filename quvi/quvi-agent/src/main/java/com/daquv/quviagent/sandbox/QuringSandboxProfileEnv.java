package com.daquv.quviagent.sandbox;

import com.daquv.quviagent.storedvalue.StoredCodes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 프로필의 환경변수 한 줄. {@code scope} 는 {@link #ALWAYS} 또는 {@link #MIRROR}. */
@Entity
@Table(name = "quring_sandbox_profile_env")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringSandboxProfileEnv {

    static final String ALWAYS = "ALWAYS";
    static final String MIRROR = "MIRROR";

    @Id
    @Column(name = "env_id", length = 36, nullable = false)
    private String envId;

    @Column(name = "profile_id", length = 36, nullable = false)
    private String profileId;

    @Column(name = "env_name", length = 64, nullable = false)
    private String envName;

    @Column(name = "env_value", length = 1000, nullable = false)
    private String envValue;

    @Column(name = "scope", length = 8, nullable = false)
    @StoredCodes(value = {"ALWAYS", "MIRROR"},
            unread = "그 환경변수를 넣지 않는다")
    private String scope;

    QuringSandboxProfileEnv(String envId, String profileId, String envName, String envValue, String scope) {
        this.envId = envId;
        this.profileId = profileId;
        this.envName = envName;
        this.envValue = envValue;
        this.scope = scope;
    }
}
