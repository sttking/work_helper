package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.ToolCallingAgentContext;
import com.daquv.quvi.agent.tool.ExecuteSqlState;
import com.daquv.quvi.agent.tool.ExecutedSqlLog;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sql.write.WriteTrail;
import lombok.Getter;
import lombok.Setter;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * MCP 데이터 표면 session 의 direct 도구 state — ExecuteSql 의 이어 읽기 번호·version·권한 속성만 든다. 번호는 이 session 의
 * 것이라 호출자마다 따로 매겨지고, session 이 끝나면 함께 사라진다.
 */
public class McpDataAgentState implements ExecuteSqlState {

    private final ToolCallingAgentContext context = new ToolCallingAgentContext();
    private final ExecutedSqlLog executedSqlLog = new ExecutedSqlLog();

    @Getter
    @Setter
    private Long versionId;
    @Getter
    @Setter
    private String queryScope;

    /** 이 호출이 사람의 승인한 답으로 다시 온 것인가 — MCP 사람 결정의 재시도만 세우고, 그 호출이 끝나면 내린다. */
    @Setter
    private boolean writeApproved;

    // 연결이 URL 로 Branch 를 읽으면 그 연결의 거절 문장 — 호출마다 세운다.
    @Setter
    private String writeRefusal;

    /** 이 호출에서 사람에게 물을 길 — 호출마다 세운다. 승인한 재시도면 그 답이 온 길이다. */
    @Setter
    private McpPersonReach personReach = McpPersonReach.NONE;

    // 물을 길이 없는 호출(elicitation 을 밝히지 않은 client, 사람 없이 연 turn)의 쓰기는 묻지 않고 거절한다 — 물었다고 남기지 않는다.
    @Override
    public boolean canAskPerson() {
        return personReach.canAsk();
    }

    @Override
    public String writeRefusal() {
        return writeRefusal;
    }

    @Override
    public boolean approvesWrite() {
        return writeApproved;
    }

    @Override
    public WriteTrail writeTrail() {
        return WriteTrail.via(personReach.via());
    }

    @Override
    public ToolCallingAgentContext agentContext() {
        return context;
    }

    // 이 표면은 호출 사이에 이어 가는 turn 이 없다 — handler 가 호출마다 그 사람의 기본 DB Source 를 푼다. 읽기 예산도 들지
    // 않아 handler 의 fallback 예산을 쓴다.
    @Override
    public StartCoordinate getStartCoordinate() {
        return null;
    }

    @Override
    public ReadBudget getReadBudget() {
        return null;
    }

    @Override
    public void seedExecutedSql(Collection<String> sql) {
        executedSqlLog.seed(sql);
    }

    void numberExecutedSqlFrom(int base) {
        executedSqlLog.numberFrom(base);
    }

    @Override
    public int recordExecutedSql(String sql) {
        return executedSqlLog.record(sql);
    }

    @Override
    public String executedSqlAt(Integer resultIndex) {
        return executedSqlLog.at(resultIndex);
    }

    /** 이 state 에서 {@code ExecuteSql} 이 성공한 문장 전부 — 사본이다. */
    public List<String> executedSql() {
        return executedSqlLog.all();
    }

    @Override
    public Map<String, Object> toPersistedStateMap() {
        return Map.of();
    }
}
