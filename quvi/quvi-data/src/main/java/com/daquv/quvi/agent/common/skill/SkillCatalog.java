package com.daquv.quvi.agent.common.skill;

import java.util.List;

/**
 * system prompt 에 상주하는 skill 목록 — 이름과 게이트 설명만. 본문은 모델이 {@code Skill} 을 부른 뒤에 온다.
 */
public final class SkillCatalog {

    private SkillCatalog() {
    }

    /**
     * @param description 이 문장만으로 로드 여부가 정해진다
     * @param group 목록 안의 묶음 머리(예: {@code Organization skills}). {@code null} 이면 머리 없이 선다
     */
    public record Line(String name, String description, String group) {

        public Line(String name, String description) {
            this(name, description, null);
        }
    }

    /**
     * 줄이 하나도 없으면 빈 문자열이다 — skill 을 안 쓰는 실행의 프롬프트는 그대로여야 한다.
     *
     * <p>함정: 로드 상태를 여기 싣지 않는다. 목록은 system prompt 에 서므로 로드할 때마다 바뀌면 그 뒤의 대화
     * 전체가 prompt cache 에서 떨어진다. 무엇이 로드됐는지는 대화에 남은 {@code Skill} 결과가 말한다.
     */
    public static String block(List<Line> lines) {
        if (lines == null || lines.isEmpty()) {
            return "";
        }
        // 머리와 줄뿐이다 — 언제·어떻게 당기는지는 Skill tool 의 description 이 말한다. 여기 문장을 덧붙이면 system 이
        // 주입 block 에 산문을 싣게 되고, 한 언어로 박혀 다른 판의 standard prompt 에도 그대로 나간다.
        StringBuilder sb = new StringBuilder("# Available skills\n");
        String group = null;
        for (Line line : lines) {
            if (line.group() != null && !line.group().equals(group)) {
                group = line.group();
                sb.append("## ").append(group).append('\n');
            }
            sb.append("- ").append(line.name()).append(": ").append(line.description() == null ? "" : line.description()).append('\n');
        }
        return sb.toString();
    }
}
