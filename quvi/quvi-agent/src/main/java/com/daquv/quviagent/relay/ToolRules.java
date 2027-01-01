package com.daquv.quviagent.relay;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.ToolChoice;

import com.daquv.quviagent.mcp.McpServerSet;

/**
 * 턴을 일으킨 사람에게 적용되는 Group 이 도구에 건 것(PID-I31) — 끈 도구는 모델에게 내놓지도 부르지도 않고, 묻는 도구는 부를 때마다 그
 * 사람의 쓰기 확인 카드를 먼저 지난다.
 *
 * @param serversOff 이 사람이 만나지 않는 MCP Server 의 등록 이름 — 도구도 연결 안내도 턴에 오지 않는다
 * @param asksWritesOf 읽기만 한다고 밝히지 않은 도구를 부를 때마다 먼저 물을 서버의 이름 — 사람이 자기 것으로 등록한 서버다
 * @param only 이 대화가 쓸 도구를 고른 것. null 이면 좁히지 않는다
 */
public record ToolRules(Set<String> off, Set<String> askFirst, ToolChoice only, Set<String> serversOff,
                        Set<String> asksWritesOf) {

    public static final ToolRules NONE = new ToolRules(Set.of(), Set.of());

    public ToolRules {
        off = Set.copyOf(off);
        askFirst = Set.copyOf(askFirst);
        serversOff = Set.copyOf(serversOff);
        asksWritesOf = Set.copyOf(asksWritesOf);
    }

    public ToolRules(Set<String> off, Set<String> askFirst, ToolChoice only, Set<String> serversOff) {
        this(off, askFirst, only, serversOff, Set.of());
    }

    public ToolRules(Set<String> off, Set<String> askFirst) {
        this(off, askFirst, null, Set.of());
    }

    public ToolRules(Set<String> off, Set<String> askFirst, Set<String> serversOff) {
        this(off, askFirst, null, serversOff);
    }

    public boolean meets(String server) {
        return !serversOff.contains(server);
    }

    public ToolRules choosing(ToolChoice only) {
        return only == null ? this : new ToolRules(off, askFirst, only, serversOff, asksWritesOf);
    }

    /**
     * {@code who} 의 턴에 맞춘 규칙 — 다른 사람이 자기 것으로 등록한 서버는 없는 것이 되고, {@code who} 자신의 것은 쓰기 전에 묻는다.
     */
    public ToolRules owning(List<McpEntry> servers, String who) {
        Set<String> away = new HashSet<>(serversOff);
        Set<String> own = new HashSet<>(asksWritesOf);
        servers.stream().filter(s -> s.onlyFor() != null).forEach(s -> (s.onlyFor().equals(who) ? own : away).add(s.name()));
        return new ToolRules(off, askFirst, only, away, own);
    }

    /** 스스로 묻는지 아무도 확인하지 않은 서버의 도구인가 — 읽기만 한다고 밝히지 않았으면 먼저 묻는다. */
    boolean asksWrites(String tool) {
        return tool != null && asksWritesOf.stream().anyMatch(server -> tool.startsWith(server + McpServerSet.SEPARATOR));
    }

    /** 같은 규칙에서 {@code tools} 는 먼저 묻지 않는다 — 부르면 늘 제 확인 카드를 세우는 도구에만 쓴다. */
    public ToolRules notAsking(Set<String> tools) {
        return new ToolRules(off, askFirst.stream().filter(name -> !tools.contains(name)).collect(Collectors.toSet()), only,
                serversOff, asksWritesOf);
    }

    public boolean turnsOff(String tool) {
        return names(off, tool) || (only != null && !only.keeps(tool));
    }

    /** Group 이 껐는가 — 대화가 쓸 도구를 고르며 뺀 것은 사람의 몫이라 여기 들지 않는다. */
    boolean closedByGroup(String tool) {
        return names(off, tool);
    }

    public boolean asksFirst(String tool) {
        return names(askFirst, tool);
    }

    // 붙은 서버 둘이 같은 이름을 내면 그 도구는 <서버>__<이름> 으로 선다(McpServerSet) — Group 이 건 이름은 서버가 붙인 이름이라 그
    // 꼴에도 걸린다. 머리를 보지 않으면 겹친 이름 하나로 Group 이 끈 도구가 살아난다.
    private static boolean names(Set<String> rule, String tool) {
        if (tool == null) {
            return false;
        }
        int cut = tool.indexOf(McpServerSet.SEPARATOR);
        return rule.contains(tool) || (cut > 0 && rule.contains(tool.substring(cut + McpServerSet.SEPARATOR.length())));
    }
}
