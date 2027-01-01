package com.daquv.quviagent.mcp;

import java.util.List;
import java.util.function.Supplier;

/**
 * 사람이 자기 대화에만 쓰려고 등록한 MCP Server — 등록부({@link AttachedServers})의 것이 아니다. 그 사람이 만든 대화에서 그 사람이 연 턴만
 * 만나고, 앱·트리거의 source·화면의 읽기는 만나지 않는다.
 *
 * <p>불변식: 이름은 {@link #PREFIX} 로 시작한다. 등록부의 이름({@link AttachedServers#NAME})에는 {@code _} 가 없어 둘은 겹칠 수 없다 — 어느
 * 쪽이 나중에 등록돼도 그렇다.
 */
@FunctionalInterface
public interface PersonalServers {

    String PREFIX = "my_";

    PersonalServers NONE = person -> List.of();

    /**
     * @param token 요청마다 읽는다. 등록이 그새 지워졌으면 던진다
     * @param route 그 서버로 가는 모든 요청이 타는 길 — 갈 수 있는 주소인지는 연결할 때마다 이 길이 본다. null 이 아니다
     */
    record Attached(McpServer server, Supplier<String> token, PcRoute route) {
    }

    /** 그 사람의 대화에 지금 붙는 것, 이름순. 부를 때마다 읽는다. */
    List<Attached> of(String person);
}
