package com.daquv.quvi.dto.dbbrowse;

import com.daquv.quvi.dto.introspection.DbTableMetadataDto;

import java.util.List;
import java.util.Map;

/**
 * 목록을 뽑은 DB 소스 + 그 소스의 테이블 목록.
 *
 * <p>소스를 가리키는 값은 binding 하나뿐이다 — 물리 접속을 여는 연결 id 는 카탈로그 전역 값이라
 * 이 표면(고객)에는 들어오지도, 나가지도 않는다.
 *
 * @param universeSourceId 이 목록이 나온 소스의 binding — 요청이 소스를 지목하지 않았을 때 서버가
 *                         고른 기본 좌표를 화면에 알려주는 자리다. 화면은 이후 요청에 이 값을 싣는다.
 * @param schema           목록을 뽑은 스키마 — 이후 preview 호출이 같은 값을 되돌려줘야 같은 테이블을 가리킨다.
 * @param remarks          관리자가 적은 테이블 비고, 테이블명 키. 비고 없는 테이블은 키가 없다. 항목 DTO 에
 *                         싣지 않는 이유: 그 DTO 는 운영자 introspection 표면과 나눠 쓴다.
 */
public record DbBrowseTablesDto(
        Long universeSourceId,
        String dbType,
        String databaseName,
        String schema,
        List<DbTableMetadataDto> tables,
        Map<String, String> remarks) {
}
