package com.daquv.quvi.dto.universe;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Builder;
import lombok.Getter;

/**
 * Universe 가 묶은 소스 하나를 <b>운영자</b> 화면에 내주는 모양 — 접속 좌표와 카탈로그 전역 id 가 실린다.
 * 고객 화면은 이것을 쓰지 않는다({@code DbBrowseSourceDto}).
 *
 * <p>id 가 둘인 이유는 둘이 서로 다른 일을 하기 때문이다 — {@code universeSourceId} 는 semantic table 이
 * 좌표로 <b>저장</b>하는 값이고, {@code dbConnectionId} 는 요청이 소스를 <b>지목</b>하고 물리 접속을
 * 여는 값이다. 화면은 지목에 후자를 싣는다.
 */
@Getter
@Builder
public class UniverseSourceDto {

    private Long universeSourceId;
    private Long dbConnectionId;
    /** 접속 좌표 한 줄 — 표시 전용이고 접속에 쓰지 않는다. */
    private String label;
    private String dbType;
    private String connectionType;
    /** 그 연결이 스스로 해석한 기본값 — 화면이 schema/catalog 칸을 채우는 데 쓴다. 접속을 열지 않는다. */
    private String defaultSchema;
    /** {@code defaultSchema} 가 빈 까닭 — transport 가 방언의 관례 기본값을 쓰지 않을 때만 싣고, 그 밖엔 null. */
    private String defaultSchemaWithheld;
    private String defaultCatalog;
    /** 직접 읽기가 보는 catalog({@code DbSource#readCatalog}) — Drift Watch 가 쓴다. 화면 계약이 아니라 내보내지 않는다. */
    @JsonIgnore
    private String readCatalog;
    private boolean active;
}
