package com.daquv.quvi.service.federation;

import java.sql.SQLException;
import java.util.List;

import com.daquv.quvi.dto.query.ColumnHeader;

/**
 * slice 를 substrate 의 temp 테이블로 <b>streaming 적재</b>하는 sink.
 *
 * <p>{@link FederationSubstrate#materialize}가 slice 전체를 힙에 받아 한 번에 batch-INSERT 하던 것과
 * 달리, producer(예: {@code SqlExecutor} 의 server-side cursor)가 행을 batch 단위로 흘려보내면 sink 가
 * 즉시 substrate 로 INSERT 하고 버린다 — slice 행을 JVM 힙에 통째로 보유하지 않는다(bounded-heap,
 * streaming spill 의 federation 적재 판).
 *
 * <p>수명: {@link #open}을 정확히 한 번(컬럼 확정 시점) 호출해 적재 테이블을 만든 뒤, batch 마다
 * {@link #accept}를 호출한다. 끝나면 {@link #close}로 적재용 PreparedStatement 를 정리한다 —
 * substrate Connection 자체는 Query Scope 수명(workflowId)이 소유하므로 닫지 않는다.
 *
 * <p>적재 컬럼은 {@link ColumnHeader}(소스 타입)로 확정하고, DuckDB 적재 타입은 sink 구현이
 * {@code TypeConformanceMapper.fromCarrier} 로 파생한다 — 적재 타입을 저장해 나르지 않는다.
 * 행은 positional {@code Object[]} 로 흘러온다(캐리어와 동일 — 이름 조회 없음).
 */
public interface FederationSliceSink extends AutoCloseable {

    /** 컬럼(이름 + 소스 타입) 확정 — 적재 테이블 생성(타입은 fromCarrier 파생). 정확히 한 번, {@link #accept} 전에. */
    void open(List<ColumnHeader> columns) throws SQLException;

    /** 한 batch 의 행(positional)을 substrate 로 INSERT. {@link #open} 이후 0회 이상 호출. */
    void accept(List<Object[]> batch) throws SQLException;

    /** 적재용 PreparedStatement 정리(substrate Connection 은 닫지 않음). 실패해도 throw 하지 않는다. */
    @Override
    void close();
}
