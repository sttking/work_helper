package com.daquv.quvi.entity.converter;

import com.daquv.quvi.config.security.QuviRole;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 역할 집합 ↔ 역할 code 를 쉼표로 이은 문자열. 빈 집합은 NULL 이다 — Oracle 이 빈 문자열을 NULL 로 읽어서, 둘을 가르면
 * DBMS 마다 답이 갈린다.
 *
 * <p>계약: 코드가 정의하지 않는 code 는 빼고 읽는다 — 던지면 그 행을 든 조회가 전부 터진다. 빠진 만큼 좁게 선다.
 */
@Converter
public class QuviRoleSetConverter implements AttributeConverter<Set<QuviRole>, String> {

    @Override
    public String convertToDatabaseColumn(Set<QuviRole> roles) {
        if (roles == null || roles.isEmpty()) {
            return null;
        }
        // 선언 순서로 적는다 — 같은 집합이 늘 같은 문자열이어야 이력 diff 가 조용하다.
        return EnumSet.copyOf(roles).stream().map(Enum::name).collect(Collectors.joining(","));
    }

    @Override
    public Set<QuviRole> convertToEntityAttribute(String stored) {
        Set<QuviRole> roles = EnumSet.noneOf(QuviRole.class);
        if (stored != null) {
            for (String code : stored.split(",")) {
                QuviRole.parse(code).ifPresent(roles::add);
            }
        }
        return Collections.unmodifiableSet(roles);
    }
}
