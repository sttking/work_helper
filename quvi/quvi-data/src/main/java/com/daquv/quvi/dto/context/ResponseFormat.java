package com.daquv.quvi.dto.context;

import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import lombok.*;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * response format 의 조회·diff 모양 — 저장되지 않는다. 행은 {@link ResponseFormatMain}(quvi_response_format_main)이고,
 * service 가 그 행에서 짓는다.
 */
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class ResponseFormat {

    private Long id;

    private String formatName;

    private String description;

    private String schema;

    @Builder.Default
    private PromptStatus status = PromptStatus.ACTIVE;

    // 어느 AgentType 의 node 용으로 의도된 response format 인지의 분류. 빈 set = universal. 행의
    // 컬럼이 아니라 Universe 단위 값(ContextScopeService)을 view 를 지을 때 입힌 것이라 diff 대상이
    // 아니고, runtime / 저장 검증에도 쓰이지 않는다.
    @Builder.Default
    private Set<AgentType> agentTypes = new HashSet<>();

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private Long versionId;

    public static final List<FieldSpec<ResponseFormat>> VERSIONED_FIELDS = List.of(
            // formatName is business key — diff-only(UI 호환), apply 는 entry.getName() 사용
            FieldSpec.readOnly("formatName", ResponseFormat::getFormatName),
            new FieldSpec<>("description", ResponseFormat::getDescription, (rf, v) -> rf.description = v),
            new FieldSpec<>("schema", ResponseFormat::getSchema, (rf, v) -> rf.schema = v));


    public boolean isActive() {
        return PromptStatus.ACTIVE == this.status;
    }

    public void update(String description, String schema, PromptStatus status) {
        if (description != null) this.description = description;
        if (schema != null) this.schema = schema;
        if (status != null) this.status = status;
    }

    public void deactivate() {
        this.status = PromptStatus.DEACTIVE;
    }
}
