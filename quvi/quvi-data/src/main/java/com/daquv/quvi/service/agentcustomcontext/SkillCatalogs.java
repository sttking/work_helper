package com.daquv.quvi.service.agentcustomcontext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.daquv.quvi.agent.common.skill.SkillCatalog;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;

/**
 * 적용될 수 있는 skill(Product skill 과 custom skill)의 목록을 프롬프트에 상주시키는 형태로 만든다 — 이름과 적용 조건만.
 *
 * <p><b>본문은 여기 없다.</b> 그것이 memory 와 skill 을 가르는 자리이고, 모델이
 * {@code Skill} 도구를 불러야 올라온다. 카탈로그가 본문을 실으면 skill 은 이름만 다른 memory 가 된다.
 */
public final class SkillCatalogs {

    private SkillCatalogs() {
    }

    /**
     * 카탈로그 한 줄이 되는 skill.
     *
     * @param name 사용자가 화면에서 보는 그 이름 — 판정의 키이자 도구 인자값이다
     * @param when 적용 조건. 이 문장만으로 발동이 정해진다
     * @param body 로드됐을 때 프롬프트에 실릴 본문. 카탈로그에는 나가지 않는다
     * @param ownerType {@code null} 이면 제품 skill — 소유자 공간 밖이라 소유가 없다
     * @param nodes 실릴 node. {@code null} 이면 자리를 정하지 않은 것이라 모든 node 에 선다(제품 skill). 빈 집합이면
     *              어디에도 서지 않는다 — 등록된 custom skill 은 언제나 고른 node 를 싣는다
     */
    public record Skill(String name, String when, String body,
                        AgentCustomContextOwnerType ownerType, Set<NodeType> nodes) {

        public Skill(String name, String when, String body, AgentCustomContextOwnerType ownerType) {
            this(name, when, body, ownerType, null);
        }

        public static Skill product(String name, String when, String body) {
            return product(name, when, body, null);
        }

        public static Skill product(String name, String when, String body, Set<NodeType> nodes) {
            return new Skill(name, when, body, null, nodes);
        }

        public boolean isProduct() {
            return ownerType == null;
        }

        /** 이 node 에 서는가 — node 가 {@code null} 이면(대응 node 없는 prompt) 선다. */
        public boolean appliesTo(NodeType node) {
            return CustomContextNodes.loadsAt(nodes, node);
        }
    }

    /** 이 node 에 서는 것만. */
    public static List<Skill> at(Collection<Skill> skills, NodeType node) {
        return skills == null ? List.of() : skills.stream().filter(s -> s.appliesTo(node)).toList();
    }

    /** 이름은 소유자 안에서 유일하고 모델이 그대로 돌려주므로, 대소문자만 풀어 찾는다. */
    public static Skill find(Collection<Skill> skills, String name) {
        if (skills == null || name == null) {
            return null;
        }
        String wanted = name.trim().toLowerCase(Locale.ROOT);
        for (Skill s : skills) {
            if (s.name() != null && s.name().trim().toLowerCase(Locale.ROOT).equals(wanted)) {
                return s;
            }
        }
        return null;
    }

    public static List<String> names(Collection<Skill> skills) {
        return skills == null ? List.of() : skills.stream().map(Skill::name).toList();
    }

    /**
     * 카탈로그에 서는 줄 — 이름과 적용 조건만. 본문은 나가지 않는다. 제품 것 → universe 것 순이다
     * — 받은 순서를 믿지 않고 여기서 가른다.
     */
    public static List<SkillCatalog.Line> lines(Collection<Skill> skills) {
        if (skills == null) {
            return List.of();
        }
        List<SkillCatalog.Line> out = new ArrayList<>();
        skills.stream().filter(Skill::isProduct)
                .forEach(s -> out.add(new SkillCatalog.Line(s.name(), s.when(), "Product skills")));
        skills.stream().filter(s -> !s.isProduct())
                .forEach(s -> out.add(new SkillCatalog.Line(s.name(), s.when(), "Organization skills")));
        return out;
    }
}
