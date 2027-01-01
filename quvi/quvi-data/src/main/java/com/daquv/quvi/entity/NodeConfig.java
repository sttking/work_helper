package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.NodeTypeConverter;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.persistence.*;
import lombok.*;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

@Entity
@Table(name = "quvi_node_config",
        uniqueConstraints = @UniqueConstraint(columnNames = {"universe_id", "version_id", "node_type"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Slf4j
public class NodeConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_node_config")
    @SequenceGenerator(name = "seq_quvi_node_config", sequenceName = "seq_quvi_node_config", allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    /** 배선은 version 의 값이다 — branch 에서 고치고 PR 로 main 에 오른다. 비어 있는 행은 기동이 옮기기 전의 옛 행뿐이다. */
    @Column(name = "version_id")
    private Long versionId;

    /** 읽은 행에서 null 이면 코드가 정의하지 않는 이름이다 — 저장소 밖으로 나가지 않는다({@link NodeTypeConverter}). */
    @Column(name = "node_type", nullable = false, length = 50)
    @Convert(converter = NodeTypeConverter.class)
    private NodeType nodeType;

    @Column(name = "context_name", length = 100)
    private String contextName;

    @Column(name = "user_prompt_description", length = 255)
    private String userPromptDescription;

    @Column(name = "system_prompt_description", length = 255)
    private String systemPromptDescription;

    @Column(name = "tool_names", length = 4000)
    private String toolNames;

    @Column(name = "node_override", length = 4000)
    private String nodeOverride;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /**
     * 저장되지 않는 사본. 쓰기가 막힌 version 의 배선을 메모리에서만 고칠 때 쓴다 — 읽어 온 행을 그대로 고치면
     * 그 행이 영속 상태로 남은 트랜잭션이 끝날 때 저장된다.
     */
    public NodeConfig unsavedCopy() {
        return new NodeConfig(id, universeId, versionId, nodeType, contextName, userPromptDescription,
                systemPromptDescription, toolNames, nodeOverride, createdAt, updatedAt);
    }

    /** 다른 version 에 저장할 사본 — id 와 생성·수정 시각은 저장할 때 새로 받는다. */
    public NodeConfig copyFor(Long targetVersionId) {
        // 전체 인자 생성자를 쓴다 — column 이 늘면 여기서 컴파일이 깨져, fork·이행이 새 칸을 조용히 버리지 않는다.
        return new NodeConfig(null, universeId, targetVersionId, nodeType, contextName, userPromptDescription,
                systemPromptDescription, toolNames, nodeOverride, null, null);
    }

    public List<String> getToolNameList() {
        if (toolNames == null || toolNames.isBlank()) {
            return Collections.emptyList();
        }
        try {
            return JsonMappers.DEFAULT.readValue(toolNames, new TypeReference<List<String>>() {});
        } catch (JsonProcessingException e) {
            // 도구 없이 도는 tool-calling node 는 겉으로 멀쩡해 보인다 — 원인을 찾을 줄은 여기서만 남길 수 있다.
            // 던지지 않는다: 기동의 SeedLoader 도 이 값을 읽어, 행 하나가 서버 전체를 세운다.
            log.warn("tool_names 를 읽지 못해 도구가 없는 node 로 읽는다 (id={}, universeId={}, versionId={}, nodeType={}, 길이={}, 앞부분='{}'): {}",
                    id, universeId, versionId, nodeType, toolNames.length(),
                    toolNames.substring(0, Math.min(200, toolNames.length())), e.getOriginalMessage());
            return Collections.emptyList();
        }
    }

    public void setToolNameList(List<String> names) {
        if (names == null || names.isEmpty()) {
            this.toolNames = null;
            return;
        }
        try {
            this.toolNames = JsonMappers.DEFAULT.writeValueAsString(names);
        } catch (JsonProcessingException e) {
            this.toolNames = null;
        }
    }

    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
