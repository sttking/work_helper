package com.daquv.quvi.dto.context;

import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.service.sl.spec.FieldSpec;
import lombok.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * tool 의 조회·diff 모양 — 저장되지 않는다. 행은 {@link ToolMain}(quvi_tool_main)이고, service 가 그 행에서 짓는다.
 */
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Tool {

    private Long id;

    private String toolName;

    private String description;

    private String parameters;

    @Builder.Default
    private PromptStatus status = PromptStatus.ACTIVE;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private Long versionId;

    public static final List<FieldSpec<Tool>> VERSIONED_FIELDS = List.of(
            // toolName is business key — diff-only(서비스 UI 호환), apply 는 entry.getName() 사용
            FieldSpec.readOnly("toolName", Tool::getToolName),
            new FieldSpec<>("description", Tool::getDescription, (t, v) -> t.description = v),
            new FieldSpec<>("parameters", Tool::getParameters, (t, v) -> t.parameters = v));


    public boolean isActive() {
        return PromptStatus.ACTIVE == this.status;
    }

    public void update(String toolName, String description, String parameters, PromptStatus status) {
        if (toolName != null) this.toolName = toolName;
        if (description != null) this.description = description;
        if (parameters != null) this.parameters = parameters;
        if (status != null) this.status = status;
    }

    public void deactivate() {
        this.status = PromptStatus.DEACTIVE;
    }
}
