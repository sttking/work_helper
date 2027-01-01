package com.daquv.quvi.dto.context;

import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import lombok.*;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * prompt 의 조회·diff 모양 — 저장되지 않는다. 행은 {@link PromptMain}(quvi_prompt_main)이고, service 가 그 행에서 짓는다.
 */
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Prompt {

    private Long promptId;

    private String promptName;

    private String description;

    private PromptStatus status;

    // 어느 AgentType 의 node 용으로 의도된 prompt 인지의 분류. 빈 set = universal. 행의 컬럼이
    // 아니라 Universe 단위 값(ContextScopeService, 이름 키)을 view 를 지을 때 입힌 것이라 diff 대상이
    // 아니고, runtime resolve / 저장 검증에도 쓰이지 않는다.
    // 주의: @Builder.Default 미사용 — custom PromptBuilder.build() 가 null 폴백을 책임진다.
    private Set<AgentType> agentTypes = new HashSet<>();

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private Long versionId;

    private String content;

    public static final List<FieldSpec<Prompt>> VERSIONED_FIELDS = List.of(
            // (promptName, description) 는 복합 BK — diff-only. apply 는 entry.getName()/getDescription() 사용.
            FieldSpec.readOnly("promptName", Prompt::getPromptName),
            FieldSpec.readOnly("description", Prompt::getDescription),
            // content 는 @Transient — applyScalarFields 로 in-memory 세팅, text_store write 는 apply 후처리.
            new FieldSpec<>("content", Prompt::getContent, (p, v) -> p.content = v));


    public static class PromptBuilder {
        public Prompt build() {
            Set<AgentType> pts = agentTypes != null ? agentTypes : new HashSet<>();
            return new Prompt(promptId, promptName, description, status, pts, createdAt, updatedAt, versionId, content);
        }
    }

    public static Prompt from(String promptName, String description) {
        return from(promptName, description, (Long) null);
    }

    public static Prompt from(String promptName, String description, Long versionId) {
        LocalDateTime now = LocalDateTime.now();
        return Prompt.builder()
                .promptName(promptName)
                .description(description)
                .versionId(versionId)
                .createdAt(now)
                .updatedAt(now)
                .status(PromptStatus.ACTIVE)
                .build();
    }

    public void deactivate() {
        this.status = PromptStatus.DEACTIVE;
        this.updatedAt = LocalDateTime.now();
    }

}
