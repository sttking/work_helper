package com.daquv.quvi.dto.mcpevent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * event 조건 하나의 저장 단위 — 이름·켬/끔·승인된 정의, 그리고 등록·수정·삭제 요청의 이력. 한 Universe 의 것 전부가
 * {@code quvi_text_store} 의 JSON 배열 하나에 산다. 정의는 요청으로만 바뀌고 요청자가 아닌 운영자가 승인해야 {@link #active} 에
 * 앉는다(MCP Server Version 과 같은 모양). 켬/끔은 승인 밖이다.
 *
 * <p>필드를 지우면 옛 이력이 안 읽히니 더하기만 한다.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class McpEventEntry {

    private String id;
    /** event name — 첫 요청에서 정해지고 바뀌지 않는다. */
    private String name;
    /** 승인된 정의가 없으면 켤 수 없다. */
    private boolean enabled;
    private Instant updatedAt;
    private String updatedBy;
    /** 지금 쓰는 정의 — 첫 등록이 승인되기 전에는 null. */
    private McpEventCondition active;
    private List<Revision> revisions = new ArrayList<>();

    public enum Kind { REGISTER, UPDATE, DELETE }

    public enum Status { PENDING, ACTIVE, SUPERSEDED, REJECTED }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Revision {
        private int revision;
        private Kind kind;
        private Status status;
        /** 요청한 정의. 삭제 요청은 그때의 승인된 정의다. */
        private McpEventCondition definition;
        private String memo;
        private String requestedBy;
        private Instant requestedAt;
        private String decidedBy;
        private Instant decidedAt;
        private String decisionNote;
    }
}
