package com.daquv.quvi.dto.setup;

import jakarta.validation.constraints.NotBlank;

import java.util.List;
import java.util.Map;

/**
 * 고른 테이블을 첫 Universe 로 들여오겠다는 요청.
 *
 * @param tableNames    비면 서비스가 "하나 이상 골라주세요"로 거절한다.
 * @param tableComments tableName → comment. null 이면 들여오기가 schema 를 다시 훑어 comment 를 읽는다.
 * @param domainNote    비면 custom memory 를 만들지 않는다.
 */
public record TableSetupRequest(
        List<@NotBlank(message = "테이블 이름이 비어 있습니다.") String> tableNames,
        Map<String, String> tableComments,
        String domainNote) {
}
