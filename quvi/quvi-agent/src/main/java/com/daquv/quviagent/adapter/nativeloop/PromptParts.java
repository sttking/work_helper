package com.daquv.quviagent.adapter.nativeloop;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.daquv.quviagent.customcontext.TurnCustomContext;
import com.daquv.quviagent.mcp.McpSkill;
import com.daquv.quviagent.runtime.tool.ProductSkills;

/** 자체 루프가 쓰는 custom context 조립을 다른 오케스트레이터에게도 연다 — 같은 글이 같은 규칙으로 서야 한다(AGH-I27). */
public final class PromptParts {

    /** 화면에서 되는 일에 도구가 없을 때의 말 — 세 오케스트레이터가 같은 글을 받는다(QRG-I8). */
    public static final String PARITY = resource("/prompts/parity.prompt");

    /** 보이스로 한 부탁에 답하는 법 — 부탁에는 표시와 데이터만 붙는다. 표시의 글은 quring-web 의 {@code voice.brief} 와 같아야 한다. */
    public static final String VOICE = resource("/prompts/voice.prompt");

    private PromptParts() {
    }

    private static String resource(String path) {
        try (InputStream in = PromptParts.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("resource not found: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + path, e);
        }
    }

    /** 이름이 제품 skill 과 겹친 custom skill 은 뺀다. */
    public static List<TurnCustomContext.Item> customSkills(List<TurnCustomContext.Item> skills) {
        return NativeLoopSession.customSkillsOf(skills);
    }

    /** 마켓 skill 은 앞선 목록과 이름이 겹치면 뺀다. */
    public static List<TurnCustomContext.Item> marketSkills(List<TurnCustomContext.Item> market,
                                                            List<ProductSkills.Skill> products,
                                                            List<TurnCustomContext.Item> organization,
                                                            List<TurnCustomContext.Item> groups,
                                                            List<TurnCustomContext.Item> person) {
        return NativeLoopSession.marketSkills(market, products, organization, groups, person);
    }

    /** memory 다음에 skill 목록이 서는 글 — 아무것도 없으면 빈 글이다. */
    public static String customContext(String instructions, TurnCustomContext held, List<ProductSkills.Skill> products,
                                       List<TurnCustomContext.Item> organizationSkills,
                                       List<TurnCustomContext.Item> groupSkills, List<TurnCustomContext.Item> personSkills,
                                       List<TurnCustomContext.Item> marketSkills, List<McpSkill> served) {
        return NativeLoopSession.customContext(instructions, held.organizationMemories(), held.groupMemories(),
                held.personMemories(), products, organizationSkills, groupSkills, personSkills, marketSkills, served);
    }
}
