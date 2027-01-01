package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * version 에 묶인(Universe 소유) custom context 본문 속 {@code [[...]]} 인용을 읽고 고쳐 쓴다.
 *
 * <p>Skill·memory 는 agent 가 SL 의 이름을 믿고 쓰는 지식이라, 그 이름이 바뀌거나 사라졌을 때 알려 주는 쪽이
 * 있어야 한다 — Table·Column·Expression·Join 의 설명과 같은 규칙이다. 개인 소유는 version 이 없어 대조할
 * 카탈로그가 정해지지 않으므로 대상이 아니다.
 */
@Component
public class CustomContextCitations {

    /** @param active 꺼져 있으면 점검하지 않는다 — 켜면 대상이 된다 */
    public record Item(Long id, String title, AgentCustomContextKind kind, boolean active,
                       String description, String body) {}

    private final AgentCustomContextRepository repository;
    private final AgentCustomContextService service;

    public CustomContextCitations(AgentCustomContextRepository repository, @Lazy AgentCustomContextService service) {
        this.repository = repository;
        this.service = service;
    }

    /** 그 version 의 Universe 소유 항목 전부. 본문이 없는 항목은 빈 문자열이다. */
    public List<Item> universeItems(Long versionId) {
        List<Item> out = new ArrayList<>();
        for (AgentCustomContext c : repository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
                versionId, AgentCustomContextOwnerType.UNIVERSE)) {
            String body = service.readBody(c.getId());
            out.add(new Item(c.getId(), c.getTitle(), c.getKind(), c.isActive(), c.getDescription(),
                    body == null ? "" : body));
        }
        return out;
    }

    /** 항목의 본문을 새 본문으로 바꿔 저장한다. 제목·적용 조건은 그대로다. */
    public void save(Item item, String newBody) {
        service.rewriteCitedBody(item.id(), newBody);
    }
}
