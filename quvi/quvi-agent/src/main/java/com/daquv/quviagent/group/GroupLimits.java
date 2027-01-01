package com.daquv.quviagent.group;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.limit.LimitKind;
import com.daquv.quviagent.limit.LimitVersions;

/** 한 Group 이 좁히는 것을 바꾸는 문 — 바꾼 뒤의 전체가 한 판으로 남는다(BND-I3). Group 을 지워 사라지는 것도 바꾸는 것이다. */
@Component
class GroupLimits {

    private final QuringGroupRestrictionRepository restrictions;
    private final QuringGroupRepository groups;
    private final LimitVersions versions;

    GroupLimits(QuringGroupRestrictionRepository restrictions, QuringGroupRepository groups, LimitVersions versions) {
        this.restrictions = restrictions;
        this.groups = groups;
        this.versions = versions;
    }

    /** 열린 트랜잭션이 있으면 그 안에서 {@code write} 를 돌린다. */
    void change(String actor, Long groupId, Runnable write) {
        versions.change(LimitKind.GROUP_RESTRICTIONS, String.valueOf(groupId), actor, () -> now(groupId), () -> {
            write.run();
            return null;
        });
    }

    private Map<String, Object> now(Long groupId) {
        Map<String, Object> out = new LinkedHashMap<>();
        groups.findById(groupId).ifPresent(g -> out.put("group", g.getName()));
        out.put("toolsOff", restrictions.values(groupId, RestrictionKind.TOOL_OFF));
        out.put("models", restrictions.values(groupId, RestrictionKind.MODEL_ALLOWED));
        out.put("toolsAsk", restrictions.values(groupId, RestrictionKind.TOOL_ASK));
        out.put("serversOnly", restrictions.values(groupId, RestrictionKind.SERVER_ONLY));
        out.put("featuresOff", restrictions.values(groupId, RestrictionKind.FEATURE_OFF));
        return out;
    }
}
