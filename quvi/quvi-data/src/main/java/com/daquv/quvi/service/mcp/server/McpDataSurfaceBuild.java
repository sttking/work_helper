package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.factory.ToolSurface;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.config.QuviRuntimeConfiguration;

import java.util.Objects;

/**
 * 데이터 표면 session 이 도구 호출 사이에 다시 쓰는 조립 — 그 사람의 main version, NL2SQL 범위의 runtime
 * 설정, 직접 도구 표면. 표면은 처음 쓰일 때 지어 넣는다. 동시에 두 호출이 지어도 같은 조립이라 늦은 쪽이 덮어도 된다.
 */
final class McpDataSurfaceBuild {

    private final String userId;
    private final Long versionId;
    // 문 하나의 연결이 옮긴 Branch 로 지었으면 그 versionId — main 으로 지었으면 null. 연결의 Branch 가 바뀌면 다시 짓는다.
    private final Long branch;
    // 조회가 설명의 인용 괄호를 남기는가 — 그 사람의 역할이 바뀌면 다시 짓는다.
    private final boolean keepsCitations;
    private final QuviRuntimeConfiguration config;
    private final long builtAtNanos;
    private volatile ToolSurface<ExecuteSqlState> surface;

    McpDataSurfaceBuild(String userId, Long versionId, Long branch, boolean keepsCitations,
                        QuviRuntimeConfiguration config, long builtAtNanos) {
        this.userId = userId;
        this.versionId = versionId;
        this.branch = branch;
        this.keepsCitations = keepsCitations;
        this.config = config;
        this.builtAtNanos = builtAtNanos;
    }

    String userId() {
        return userId;
    }

    boolean freshFor(String userId, long nowNanos, long ttlNanos) {
        return Objects.equals(this.userId, userId) && nowNanos - builtAtNanos < ttlNanos;
    }

    Long branch() {
        return branch;
    }

    boolean keepsCitations() {
        return keepsCitations;
    }

    Long versionId() {
        return versionId;
    }

    QuviRuntimeConfiguration config() {
        return config;
    }

    /** 아직 짓지 않았으면 null. */
    ToolSurface<ExecuteSqlState> surface() {
        return surface;
    }

    void keepSurface(ToolSurface<ExecuteSqlState> surface) {
        this.surface = surface;
    }
}
