package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * addJoin args. name 은 식별자(version 안에서 유일), expr 은 FROM 절 뒤에 그대로 붙는 join 절이다.
 * 예: {@code "LEFT JOIN orders ON orders.user_id = users.id"},
 * {@code "CROSS JOIN calendar_dim"},
 * {@code "INNER JOIN B USING (id, tenant)"},
 * {@code "LEFT JOIN LATERAL (SELECT ...) AS sub ON true"}. 설명은 expr 안 주석이다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AddJoinArgs(
        String name,
        String expr) {}
