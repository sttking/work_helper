package com.daquv.quvi.dto.query;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 컬럼 메타데이터 DTO
 * SQL 쿼리 결과의 컬럼 정보를 담는 클래스 (응답 조립 산물 — SQL 결과 캐리어가 아니다).
 */
// 저장된 옛 응답에 지금 없는 칸(걷어낸 codeMappingKey 등)이 있어도 읽는다.
@JsonIgnoreProperties(ignoreUnknown = true)
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ColumnMetadata {
    private String column;
    private String type;            // 표시 타입 (LLM/SL/캐시가 채우는 닫힌 어휘). 소스 타입이 아니다.
    private String label;

    // 소스 타입 — 캐리어 헤더(ColumnHeader.type)에서 additive 로 채운다. 표시 타입(type)과
    // 다르다: type 은 LLM/SL 산물이고, physicalType 은 소스가 말한 타입 그대로다. null 이면 직렬화 생략.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String physicalType;

    // API 호출자가 가려야 하는 컬럼이면 "Y" 와 그 정책명 — 둘은 함께 있거나 함께 없다("Y" 만 있는 표시는 호출자와
    // 합의한 형식에 없다). 해당 없으면 둘 다 null 이라 직렬화되지 않는다.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String mask;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String maskPolicy;

    // 내부 처리용: 이 헤더가 유래한 이름 (응답 미포함). 두 가지가 같은 칸에 온다 — alias 출력
    // 컬럼의 원본 source(select_alias_trace)와, 관문의 이름 해소가 되짚어 준 의미 이름
    // (ColumnOriginTrace). 치환이 alias 를 안 붙여 논리 이름이 헤더에서 사라지므로, 라벨 해소는
    // 이 값을 헤더 이름보다 먼저 본다. 되짚을 수 없으면 null.
    @JsonIgnore
    private String sourceColumn;

    // 내부 처리용: 이 헤더의 원본 컬럼이 속한 실테이블 (응답 미포함). 같은 컬럼명이 여러 테이블에
    // 있을 때 라벨을 그 테이블의 것으로 고르는 근거다. 소속을 단정할 수 없으면 null.
    @JsonIgnore
    private SourceTable sourceTable;

    /**
     * 원본 컬럼이 속한 실테이블. 테이블 이름은 소스마다 겹칠 수 있어 소스 binding 과 짝으로만 뜻이 선다.
     * schema 는 싣지 않는다(이름 해소가 한정자를 떼고 이름만 넘긴다) — 한 소스에 같은 이름의 테이블이 schema 마다
     * 있으면 이 값으로는 어느 쪽인지 가를 수 없다.
     *
     * @param universeSourceId 그 문장이 실제로 도는 소스 binding ({@code quvi_universe_source})
     * @param table            실행 SQL 이 부른 물리 테이블 이름
     */
    public record SourceTable(Long universeSourceId, String table) {
    }

    /** 이름·표시 타입·라벨만 아는 메타데이터 — 나머지는 후속 단계가 채운다. */
    public ColumnMetadata(String column, String type, String label) {
        this(column, type, label, null);
    }

    public ColumnMetadata(String column, String type, String label, String sourceColumn) {
        this(column, type, label, null, null, null, sourceColumn, null);
    }

    /**
     * 캐리어 헤더 기준으로 컬럼명 + 소스 타입(physicalType)을 채운 뼈대 메타데이터 리스트 생성.
     * type(표시)/label 은 null — LabelNode 가 후속 LLM 호출/SL 로 채운다. 0행이어도 헤더가 있으므로
     * 컬럼이 사라지지 않는다(첫 행 keySet 재구성 금지 패턴의 대체).
     */
    public static List<ColumnMetadata> skeletonFromHeader(
            List<ColumnHeader> columns) {
        List<ColumnMetadata> cols = new ArrayList<>();
        if (columns == null) {
            return cols;
        }
        for (ColumnHeader h : columns) {
            if (h == null || h.name() == null) {
                continue;
            }
            ColumnMetadata meta = new ColumnMetadata(h.name(), null, null);
            meta.setPhysicalType(h.type() != null ? h.type().name() : null);
            cols.add(meta);
        }
        return cols;
    }

    /**
     * 컬럼명 리스트 기준으로 컬럼명만 채운 뼈대 메타데이터 리스트 생성.
     * type/label 은 null — 후속 resolve(SL/캐시) 단계가 채운다.
     * 실행 없이(NO_EXECUTION) 파싱으로 얻은 출력 컬럼에 사용.
     */
    public static List<ColumnMetadata> skeletonFromColumnNames(List<String> names) {
        return skeletonFromColumnNames(names, null);
    }

    /**
     * {@link #skeletonFromColumnNames(List)} + select_alias_trace 운반.
     * alias 출력 컬럼은 {@code aliasTrace}(alias_lower → source_column)로 원본 source 를 채워
     * 후속 resolve 가 alias 미스 시 원본 Column Label 로 폴백할 수 있게 한다.
     */
    public static List<ColumnMetadata> skeletonFromColumnNames(List<String> names,
            Map<String, String> aliasTrace) {
        List<ColumnMetadata> cols = new ArrayList<>();
        if (names == null) {
            return cols;
        }
        for (String name : names) {
            if (name != null && !name.isBlank()) {
                ColumnMetadata meta = new ColumnMetadata(name, null, null);
                if (aliasTrace != null && !aliasTrace.isEmpty()) {
                    meta.setSourceColumn(aliasTrace.get(name.toLowerCase(Locale.ROOT)));
                }
                cols.add(meta);
            }
        }
        return cols;
    }
}
