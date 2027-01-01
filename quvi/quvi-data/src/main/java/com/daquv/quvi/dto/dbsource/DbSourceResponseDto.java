package com.daquv.quvi.dto.dbsource;

import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.ConnectionType;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DbSourceResponseDto {

    /** PROXY catalog 한정 방언인데 Database(catalog)가 비어 질의가 2-part 로 나간다. 저장은 됐다. */
    public static final String WARNING_CATALOG_UNQUALIFIED = "CATALOG_UNQUALIFIED";

    private Long id;
    /**
     * 이 연결을 사람에게 가리켜 보이는 한 줄(접속 좌표 URL). <b>표시 전용이고 접속에 쓰지 않는다.</b>
     * 목록으로 받은 값은 그 목록 안에서 겹치지 않도록 이미 갈려 있다 — 소비처가 다시 조합하면
     * 같은 연결이 화면마다 다르게 불린다.
     */
    private String label;
    private DbType dbType;
    private ConnectionType connectionType;
    private String host;
    private Integer port;
    private String databaseName;
    private String dbUserId;
    private String dbUserPw;
    private String schemaName;
    private String sid;
    private String status;
    /**
     * status 를 DbSource 가 쓰는 규칙 그대로 해석한 값. 소비처가 status 문자열을 직접 비교하지 않게
     * 하려고 싣는다 — 그 비교가 화면마다 복사되면 실행 게이트와 갈라진다.
     */
    private Boolean active;
    /**
     * 현재 사용자에게 매핑되어 있는지 여부
     */
    private Boolean isMappedToCurrentUser;

    /**
     * 등록·편집 응답에만 싣는 경고 코드 — 저장은 됐지만 운영자가 알아야 하는 것. 목록 조회에서는 비어 있다.
     */
    @Setter
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<String> warnings;
}
