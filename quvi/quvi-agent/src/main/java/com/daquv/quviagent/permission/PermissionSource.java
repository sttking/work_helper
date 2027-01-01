package com.daquv.quviagent.permission;

import java.util.List;

/**
 * 권한을 선언하는 부품 — 각 부품이 자기 패키지에서 이 빈으로 자기 권한을 더한다. 정적 선언을 갖게 되는 pre-built 앱·확장 MCP Server
 * 도 같다. 선언은 시작할 때 한 번 모이고 고객의 입력으로 늘지 않는다.
 */
public interface PermissionSource {

    List<Permission> declared();
}
