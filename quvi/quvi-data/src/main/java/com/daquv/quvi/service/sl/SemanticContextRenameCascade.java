package com.daquv.quvi.service.sl;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.event.SemanticCacheEvents;

import lombok.RequiredArgsConstructor;

/**
 * Semantic Context Skill 의 이름이 바뀔 때 그 이름을 {@code [[...]]} 로 인용한 글을 새 이름으로 고쳐 쓴다 — 그 version 의
 * 테이블·컬럼 설명, Expression·Join 의 주석(SQL 은 건드리지 않는다), 다른 Universe custom context 본문. memory 는 인용이
 * 가리킬 수 없으니 그 이름이 바뀌어도 아무것도 고치지 않는다.
 *
 * <p>함정: 이름이 바뀌는 그 항목 자신의 본문은 여기서 저장하지 않는다 — 저장 경로가 곧 쓸 본문으로 덮기 때문이다.
 * 그 본문은 {@link #renameInBody} 를 거쳐 저장한다.
 */
@Component
@RequiredArgsConstructor
public class SemanticContextRenameCascade {

    private final SemanticContexts semanticContexts;
    private final SlCascadeService cascadeService;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 이름을 옮기기 <b>전에</b> 부른다 — 인용이 가리킬 수 있는가는 지금 이름에 걸린 배선으로 판정한다.
     *
     * @return 인용을 고쳐 썼으면 true. 그때 호출자는 저장할 본문에도 {@link #renameInBody} 를 건다
     */
    public boolean rewriteCitations(AgentCustomContext item, String newTitle) {
        String oldTitle = item.getTitle();
        if (oldTitle == null || newTitle == null || oldTitle.equals(newTitle) || !semanticContexts.isCitable(item)) {
            return false;
        }
        // 같은 이름의 Expression·Join 이 있으면 그 인용은 그것을 가리킨다(인용의 해석 순서) — 고치면 남의 인용을 옮긴다.
        Long versionId = item.getVersionId();
        if (SemanticIdentityHelper.resolveExpression(expressionRepository, versionId, oldTitle).isPresent()
                || SemanticIdentityHelper.resolveJoin(joinRepository, versionId, oldTitle).isPresent()) {
            return false;
        }
        cascadeService.renameNameCitations(versionId, oldTitle, newTitle, item.getId());
        // 고쳐 쓴 테이블 설명·Expression 주석은 retriever·참조 색인의 입력이다 — 색인을 여기서 고르지 않고 다른 Semantic
        // Layer 쓰기와 같이 Version 변경 하나로 커밋 뒤에 비운다.
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
        return true;
    }

    public static String renameInBody(String body, String oldTitle, String newTitle) {
        return DescriptionCitations.renameName(body, oldTitle, newTitle);
    }
}
