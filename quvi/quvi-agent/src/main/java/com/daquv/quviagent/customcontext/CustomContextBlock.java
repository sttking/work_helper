package com.daquv.quviagent.customcontext;

import java.util.ArrayList;
import java.util.List;

/**
 * system prompt 끝의 custom context 자리에 서는 글 — quvi-data 의 {@code {custom_context}} 값과 같은 모양이다: 조직 memory → Group memory(Group
 * 마다 한 블록) → 개인 memory → skill 목록(Product → 조직 → Group → 개인 → 마켓 → 데이터 서버). 빈 쪽은 머리째 빠지고, 아무것도 없으면 빈
 * 글이다.
 *
 * <p>산문을 덧붙이지 않는다 — 블록에 서는 것은 등록된 본문과 그 머리·경계뿐이고, 어느 층이 앞서는지는 그렇게 말하고 싶은 사람이 자기
 * memory 에 쓴다. 이름은 memory 블록에 싣지 않는다(관리용 라벨이지 지시가 아니다).
 */
public final class CustomContextBlock {

    // 머리는 모델이 읽는다 — 코드의 소유 이름이 아니라 모델이 아는 말로 누구의 지시인지를 적는다.
    static final String ORGANIZATION_HEADING = "# Organization memory";
    static final String GROUP_HEADING = "# Group memory";
    static final String USER_HEADING = "# User memory";
    /** 같은 소유에 켜진 memory 가 여럿일 때의 경계 — 하나만 켜지지만, 켜기 전에 여럿이 켜져 있던 것은 그대로 싣는다. */
    private static final String SEPARATOR = "\n\n---\n\n";

    public static final String PRODUCT_SKILLS = "Product skills";
    public static final String ORGANIZATION_SKILLS = "Organization skills";
    public static final String GROUP_SKILLS = "Group skills";
    public static final String USER_SKILLS = "User skills";
    public static final String MARKET_SKILLS = "Market skills";
    public static final String DATA_SERVER_SKILLS = "Data server skills";

    /** 목록 한 줄 — 이름과 적용 조건만. 본문은 모델이 {@code Skill} 을 부를 때 온다. */
    public record Line(String name, String description, String group) {
    }

    private CustomContextBlock() {
    }

    /** 조직 블록이 앞, 개인 블록이 뒤 — 순서는 서열을 뜻하지 않는다. */
    public static String memories(List<String> organization, List<String> person) {
        return memories(organization, List.of(), person);
    }

    /**
     * 조직 블록, Group 블록들, 개인 블록 차례 — 순서는 서열을 뜻하지 않는다.
     *
     * @param groups Group 마다의 memory 본문, Group 이름 순 — 한 Group 이 한 블록이다
     */
    public static String memories(List<String> organization, List<List<String>> groups, List<String> person) {
        List<String> blocks = new ArrayList<>();
        blocks.add(render(organization, ORGANIZATION_HEADING));
        groups.forEach(g -> blocks.add(render(g, GROUP_HEADING)));
        blocks.add(render(person, USER_HEADING));
        return String.join("\n\n", blocks.stream().filter(b -> !b.isEmpty()).toList());
    }

    /**
     * 줄이 없으면 빈 글이다. 함정: 로드 상태를 여기 싣지 않는다 — 목록은 system prompt 에 서므로 로드할 때마다 바뀌면 그 뒤의 대화 전체가
     * prompt cache 에서 떨어진다.
     */
    public static String catalog(List<Line> lines) {
        if (lines.isEmpty()) {
            return "";
        }
        // 머리와 줄뿐이다 — 언제·어떻게 당기는지는 Skill 도구의 설명이 말한다.
        StringBuilder sb = new StringBuilder("# Available skills\n");
        String group = null;
        for (Line line : lines) {
            if (line.group() != null && !line.group().equals(group)) {
                group = line.group();
                sb.append("## ").append(group).append('\n');
            }
            sb.append("- ").append(line.name()).append(": ")
                    .append(line.description() == null ? "" : line.description()).append('\n');
        }
        return sb.toString();
    }

    /** memory 블록과 skill 목록을 잇는다 — 빈 것은 빠진다. */
    public static String assemble(String memories, String catalog) {
        List<String> parts = new ArrayList<>();
        if (!memories.isEmpty()) {
            parts.add(memories);
        }
        if (!catalog.isBlank()) {
            parts.add(catalog.strip());
        }
        return String.join("\n\n", parts);
    }

    private static String render(List<String> bodies, String heading) {
        List<String> items = bodies.stream().filter(b -> b != null && !b.isBlank()).map(String::strip).toList();
        return items.isEmpty() ? "" : heading + "\n" + String.join(SEPARATOR, items);
    }
}
