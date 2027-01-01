package com.daquv.quvi.dto.auth;

import java.util.List;

/**
 * 역할 하나 — 배포 전체에 걸리는가, IdP 로 줄 수 있는가, 지금 몇 명이 갖고 있나, 그 일을 함께 하는 아래 단계(Semantic Layer
 * 사다리 밖이면 빈 목록). {@code holders} 는 이 역할을 받은 사람이다 — 위 단계를 받아 이 일을 하는 사람은 세지 않는다.
 */
public record RoleInfo(String role, boolean deploymentWide, boolean idpGrantable, long holders, List<String> implies) {
}
