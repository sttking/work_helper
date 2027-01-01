package com.daquv.quviagent.permission;

import java.util.List;
import java.util.Optional;

/**
 * 시작 뒤에도 바뀌는 선언 — 등록된 밖의 MCP Server 가 알린 scope 가 그것이다. 부품의 정적 선언({@link PermissionSource})과 달리 읽을
 * 때마다 지금의 것을 준다. 이름이 정적 선언과 겹치지 않게 하는 것은 선언을 받아 두는 쪽의 몫이다.
 */
public interface LivePermissions {

    List<Permission> declared();

    Optional<Permission> find(String name);
}
