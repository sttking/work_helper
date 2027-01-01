package com.daquv.quvi.dto.codemapping;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CodeMappingDto {

    private Long id;
    private String columnHint;
    private String description;
    private String collectionQuery;
    /** 코드값을 이어 붙인 column 들({@code 테이블.컬럼} 쉼표). 수정에서 null 은 바꾸지 않음, 빈 문자열은 지움. */
    private String combinedColumns;
    private String schedule;
    /** 수집 문장이 누구의 권한으로 나가는가. 비면 등록·수정하는 사람이 선다. */
    private String collectionOperatorUserId;
    /** 이 매핑이 매달린 anchor. 생성·수정의 입력이자 조회의 출력. */
    private Long universeId;
    /** 출력 전용 — 이 행이 속한 version. 쓰기의 좌표는 요청 파라미터와 행이 정하고 이 값은 읽지 않는다. */
    private Long versionId;
    /** 표시용 — 이 매핑이 선 Universe 의 DB 소스. 소스가 여럿이면 전부 실린다. 접속 경로로 쓰지 않는다. */
    private String dbConnectionName;
    private LocalDateTime lastCollectedAt;
    private String lastCollectionStatus;
    private String lastCollectionMessage;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private Integer valueCount;
    /** 출력 전용 — valueCount 중 직접 입력 값. 나머지는 가려지지 않은 수집 값이다. */
    private Integer manualValueCount;
    private Integer autoValueCount;
    /**
     * 출력 전용 — 이 행의 시점으로 본 다음 자동 수집. 수집 쿼리가 없거나 시점이 manual 이거나 active main 의 행이 아니면
     * null — 자동 수집은 active main 의 시점만 돌아서, branch 행의 시점은 merge 뒤에야 회차가 정해진다.
     */
    private LocalDateTime nextCollectionAt;
    /**
     * 출력 전용 — 한 번도 수집하지 않아 {@code nextCollectionAt} 이 다음 tick(지금)인 행에서, cron 이 지금 뒤에 맞는 첫 시각.
     * 그 밖의 행·맞는 날이 없는 cron 이면 null. 지금은 화면을 열 때마다 바뀌어 그것만으로는 시점을 말하지 못한다.
     */
    private LocalDateTime nextScheduledAt;
}
