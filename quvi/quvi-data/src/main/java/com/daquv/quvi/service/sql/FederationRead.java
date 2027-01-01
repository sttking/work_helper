package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.service.federation.FederationSliceSink;

import java.util.List;

/**
 * 결과 전체 행 수를 <b>읽기 전에</b> 아는 source(BigQuery·Salesforce)의 federation 추출 읽기 핸들. 질의는 이미 돌았고 결과만
 * 남아 있다 — 호출자는 행 수를 보고 넘칠 것이 확정된 적재를 시작하지 않을 수 있다.
 *
 * <p>계약: {@link #streamTo} 와 {@link #drainTo} 중 하나를 한 번만 부른다(page 는 되감기지 않는다).
 */
public interface FederationRead {

    /** 결과 스키마 — 그 source 가 알린 타입이 1차 타입원이다. */
    List<ColumnHeader> columns();

    /** source 가 보고하는 결과 전체 행 수. */
    long totalRows();

    /**
     * 결과를 batch 로 {@code sink} 에 흘린다 — {@code sink.open} 한 번, 그 뒤 batch 마다 accept.
     *
     * @return 실제로 흘린 행 수. {@link #totalRows} 와 다르면 경고를 남긴다
     */
    long streamTo(int batchSize, FederationSliceSink sink);

    /**
     * 적재 없이 조회 갈래로만 흘린다 — 일반 조회와 같이, 받는 쪽이 그만 받겠다고 하면 남은 page 를 받지 않을 수 있다.
     */
    void drainTo(int batchSize, SqlExecutor.RowBatchHandler handler);
}
