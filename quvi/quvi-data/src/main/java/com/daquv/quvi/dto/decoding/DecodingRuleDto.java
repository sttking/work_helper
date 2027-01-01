package com.daquv.quvi.dto.decoding;

import java.time.LocalDateTime;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Decoding Rule 하나 — 화면이 이 field 이름 그대로 읽고 쓴다. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DecodingRuleDto {

    private Long id;
    /** 출력 전용 — 쓰기의 좌표는 요청 파라미터와 행이 정한다. 다른 Universe 를 실어 오면 거부한다. */
    private Long universeId;
    /** 출력 전용 — 이 행이 속한 version. */
    private Long versionId;
    /** 비면 kind 가 걸리는 node. 다른 node 는 거절한다. */
    private String nodeType;
    /** 비면 {@code VALUE_PENALTY}. */
    private String kind;
    /** 비면 kind 가 걸리는 site. 다른 site 는 거절한다. */
    private String site;
    /** 출력 전용 — {@code *} 이거나 target 위치의 digest. 규칙의 자연키 칸이다. */
    private String targetKey;
    /** 지목한 Physical Column. 생성에서 null 은 {@code *} 규칙, 수정에서 null 은 바꾸지 않음. */
    private DecodingRuleTargetDto target;
    /** 출력 전용 — {@code db.schema.table.column}(빈 조각은 건너뜀). {@code *} 규칙은 null. */
    private String physicalName;
    /** 출력 전용 — 이 version 에서 target 을 싣는 활성 semantic column 의 {@code table.column}. null 이면 이 version 에서 하는 일이 없다. */
    private String semanticName;
    /** 생성에서 null 은 켜짐, 수정에서 null 은 바꾸지 않음. */
    private Boolean enabled;
    private String description;
    /** kind 가 읽는 설정 — 값 규칙은 {@code strength}·{@code operator}·{@code schedule}, 답변 본문 규칙은 {@code strength}·{@code sets}. 수정은 통째로 바꾼다 — 빠진 key 는 지워진다. */
    private Map<String, String> params;
    /** 출력 전용 — column 규칙의 Operator 가 지금도 유효한가. {@code *} 규칙은 null. */
    private Boolean operatorValid;
    /** 출력 전용. 켜진 column 규칙이 모델 서버에 실리지 않는 사유({@code LeaveOut} 이름). 실리거나 꺼졌거나 {@code *} 규칙이면 null. */
    private String leftOut;
    /**
     * 출력 전용. 실리는 column 규칙이 그 규칙의 강도(자기 것, 없으면 {@code *} 의 것)와 다르게 실릴 때의 강도 — 같은 이름 묶음은 가장
     * 약한 강도로 실린다. 같게 실리거나 실리지 않으면 null.
     */
    private Integer sentStrength;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
