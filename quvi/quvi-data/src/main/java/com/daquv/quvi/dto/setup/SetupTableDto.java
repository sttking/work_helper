package com.daquv.quvi.dto.setup;

/**
 * 설치 화면의 테이블 목록 한 줄.
 *
 * @param comment DB 의 table comment. 없으면 null. 화면이 들여오기 요청에 그대로 돌려보내므로 서버가
 *                schema 를 다시 훑지 않는다
 */
public record SetupTableDto(String tableName, String comment) {
}
