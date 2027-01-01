package com.daquv.quvi.dto.auth;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;

import java.time.LocalDateTime;

/** 한 사람에게 붙은 역할 하나와 그 출처. 같은 역할이 두 출처로 함께 설 수 있다. */
public record RoleGrantDto(QuviRole role, UserRoleSource source, String grantedBy, LocalDateTime grantedAt) {

    public static RoleGrantDto of(UserRole row) {
        return new RoleGrantDto(row.getRole(), row.getSource(), row.getGrantedBy(), row.getGrantedAt());
    }
}
