package com.daquv.quvi.service.mcp.server;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;

/**
 * MCP 정방향 서버의 표면. 연결이 서는 표면은 둘이다 — 문 하나({@link #ONE})와, chat 의 Orchestrator·URL 로 Branch 를 읽는 연결이 서는
 * {@link #DATA}. 두 경로({@code /mcp/data}·{@code /mcp})는 모두 문 하나로 간다.
 *
 * <p>{@link #BOT}·{@link #DATA} 는 도구가 선 <b>반쪽</b>의 이름이기도 하다 — Tool Policy 접두사({@code quvi:<tool>} 와
 * {@code quvi-data:<tool>})·Guardrail·Audit Log 의 표면 이름이 그 반쪽의 것이다({@link #halfOf}). BOT 은 연결이 서는 표면이
 * 아니다: 그 반쪽의 도구는 문 하나에서 도구마다 역할로 걸러진다.
 *
 * <p><b>{@link #branchScoped}</b> — 대상이 branch 로 version 이 갈리는가. operator tools 의 대상(semantic layer)은 branch 로 갈려
 * pin·fork·채널 포인터·{@code branch} prompt 가 전부 필요하지만, DATA(질문→답)은 사람이 옮기는 Branch 가 없다. 그래서 branch 기계를
 * 태우면 아무 대상도 없는 포인터를 읽고 광고하지 않을 슬래시 커맨드를 광고하게 된다. DATA 연결이 읽을 Branch 는
 * 연결 주소({@code ?branch=})가 고정하고 아무도 옮기지 않는다({@link McpBranchRead}) — 이 축과 따로다.
 *
 * <p>어느 표면이든 신원은 사람이 직접 동의해 받은 OAuth access token 하나다 — 위임 헤더({@code X-Quvi-User-Id})는 받지 않는다.
 * 신원은 session 에 pin 되고 매 호출 다시 확인한다.
 *
 * <p><b>함정 — {@code branchScoped} 는 안전 비대칭이기도 하다.</b> operator tools 의 write 는 항상 non-main branch 에
 * 떨어져 병합 전까지 되돌릴 수 있지만(main 직접 write 금지), branch 가 없는 write 는 <b>호출 즉시 라이브
 * 데이터</b>다. 표면을 늘릴 때 "branch 가 없어 간단하다" 를 "위험이 적다" 로 읽지 말 것.
 */
@Getter
@RequiredArgsConstructor
public enum McpSurface {

    /**
     * operator tools 의 반쪽 — semantic layer·context 편집, 디버깅 read, runTest. 연결이 서는 표면이 아니고 자기 주소의
     * resource 도 아니다 — 경로·resource 이름은 문 하나의 것이고, 서버 이름({@code quvi})만 Tool Policy 접두사로 남는다.
     */
    BOT(McpServer.ENDPOINT_DATA, "quvi", "QUVI Data", true),
    /**
     * 데이터 평면 — SQL 을 직접 쓰는 도구들, 그 SQL 을 다시 돌 수 있게 두는
     * Data Endpoint 도구({@code CreateDataEndpoint}·{@code CallDataEndpoint} 등). 서버 이름은 Tool Policy 의 표면
     * 접두사({@code quvi-data:<tool>})이자 OAuth scope 이름이다 — 옛 {@code quvi-nl2sql} 정책은
     * {@code DataSurfaceNameMigration} 이 기동 때 옮긴다. 연결로는 chat 의 Orchestrator 와 URL 로 Branch 를 읽는 연결이 선다.
     */
    DATA(McpServer.ENDPOINT_DATA, "quvi-data", "QUVI Data", false),
    /**
     * 문 하나 — 데이터 도구와 operator tools 가 한 목록에 서고, operator tools 는 도구마다 역할로 거른다
     * ({@code ToolAccess#of}). 두 경로가 모두 이 표면이다. 경로·서버 이름은 DATA 의 것이라 OAuth resource·Tool Policy
     * 표면 이름이 새로 생기지 않는다 — 도구마다 그 도구의 반쪽({@link #halfOf})이 정책 접두사를 정한다. 대상이 Branch 로 갈리는
     * operator tools 가 있어 Branch 기계가 선다.
     */
    ONE(McpServer.ENDPOINT_DATA, "quvi-data", "QUVI Data", true);

    /** 반쪽이 이름 붙이는 Tool Policy 표면 목록은 이것만 돈다 — OAuth resource 는 반쪽마다 있지 않고 문 하나의 주소 하나다. */
    public static final List<McpSurface> PATHS = List.of(BOT, DATA);

    /** canonical 경로 — 반쪽이든 문 하나든 {@code /mcp/data} 다. {@link McpServer#ENDPOINT_LEGACY} 는 별칭이라 여기 없다. */
    private final String path;
    /** {@code initialize} 의 {@code serverInfo.name} — client 목록에서 표면을 구분한다. */
    private final String serverName;
    /**
     * protected resource metadata 의 {@code resource_name} — MCP client 의 목록과, 등록부가 이름을 제안할 때 쓰는 사람이 읽는 이름이다.
     * 면 이름을 덧붙이면 {@code QUVI quvi-data} 처럼 이름이 겹치므로 따로 적는다: 소문자 영숫자로 고치면 {@link #serverName} 이 되는 꼴이다.
     */
    private final String resourceName;
    /**
     * 대상이 branch 로 version 이 갈리는가. true 면 branch pin/fork·채널 포인터·{@code prompts} 광고가
     * 모두 걸리고, false 면 그 전부가 해당 없음이다.
     */
    private final boolean branchScoped;

    /** 이 표면이 데이터 도구를 내는가 — DATA 와 ONE. */
    public boolean servesData() {
        return this != BOT;
    }

    /** 이 표면이 operator tools 를 내는가 — BOT 과 ONE. */
    public boolean servesOperations() {
        return this != DATA;
    }

    /**
     * 이 표면에서 그 도구가 서는 반쪽 — Tool Policy 접두사·Guardrail·Audit 의 표면 이름이 그 반쪽의 것이다. BOT·DATA 는 자기 자신.
     *
     * @param operatorTool ONE 에서 그 도구가 operator tool 인가 — 데이터 도구와 이름이 같으면 데이터 도구다
     */
    public McpSurface halfOf(boolean operatorTool) {
        return this != ONE ? this : operatorTool ? BOT : DATA;
    }
}
