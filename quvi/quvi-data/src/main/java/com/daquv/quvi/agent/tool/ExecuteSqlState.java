package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentDomainState;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sql.write.WriteTrail;

import java.util.Collection;

/** {@link ExecuteSqlHandler} 가 state 에서 읽는 것 — operator tools 와 MCP 데이터 표면이 각자의 state 로 채운다. */
public interface ExecuteSqlState extends AgentDomainState {

    /**
     * 시작점(agent turn·MCP 호출)에 푼 기본 DB Source. null 이면 시작점이 없는 state(MCP 데이터 표면)라 handler 가
     * 호출마다 푼다. 풀었으면 handler 는 다시 풀지 않는다 — 사용자의 지금 Universe 를 다시 읽으면 Branch 는 시작점의
     * 범위인데 소스만 새 범위를 가리킨 채 돈다.
     */
    StartCoordinate getStartCoordinate();

    /** 이 호출이 읽을 SL version — agent 는 session 의 target branch, MCP 데이터 표면은 그 사람 Universe 의 main. */
    Long getVersionId();

    /** null 이면 handler 의 fallback 예산. */
    ReadBudget getReadBudget();

    /** null 이면 보관(load)이 서지 않는다. */
    String getQueryScope();

    void seedExecutedSql(Collection<String> sql);

    /** @return 그 문장의 resultIndex, 내줄 수 없으면 -1 */
    int recordExecutedSql(String sql);

    /** {@code resultIndex} 의 문장 — 없으면 {@code null}. */
    String executedSqlAt(Integer resultIndex);

    /**
     * 읽기 전용이 아닌 문장을 사람에게 물을 수 있는가 — 물을 길이 없는 자리에서 쓰기는 돌지 않는다. 기본은 없음이다: 새 state 가
     * 이것을 잊으면 묻지 못한 쓰기가 거절될 뿐이다.
     */
    default boolean canAskPerson() {
        return false;
    }

    /**
     * null 이 아니면 읽기 전용이 아닌 문장을 묻지도 돌리지도 않는다 — 물을 사람이 없는 쓰기로 거절하고 그 까닭으로 이 문장을 낸다.
     * 승인한 답도 이것을 넘지 못한다.
     */
    default String writeRefusal() {
        return null;
    }

    /** 이 호출이 사람이 승인한 쓰기인가 — 그 사람의 누름·답만 참이다. agent 가 넘긴 인자로는 참이 되지 않는다. */
    default boolean approvesWrite() {
        return false;
    }

    /** 이 호출의 쓰기 줄이 남길 물은 길 — 모르면 {@link WriteTrail#NONE}. */
    default WriteTrail writeTrail() {
        return WriteTrail.NONE;
    }

    /** {@code source} 가 null 이면 그 Universe 에 DB Source 가 없다 — 다시 풀지 않고 거절한다. */
    record StartCoordinate(DbSource source) {
    }
}
