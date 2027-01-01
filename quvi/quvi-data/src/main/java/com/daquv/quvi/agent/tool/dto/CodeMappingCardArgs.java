package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * EditCodeMappings 의 인자 — mapping 은 columnHint 로, 직접 입력 값은 (name, codeValue) 로 가리킨다. 정의의 수정(editMapping)에서
 * null 은 바꾸지 않는다. op 마다 받는 칸은 {@code CodeMappingCardHandler} 가 정한다.
 *
 * @param name      editValue: 고칠 직접 입력 값의 이름. createFolder·renameFolder: 폴더 이름
 * @param codeValue editValue: 고칠 값의 코드 — 그 이름의 직접 입력 값이 하나면 null 이어도 된다
 * @param sessionId 카드에만 싣는다 — [적용] 은 대화 밖에서 돌아 그 파일이 있는 작업 공간을 이것으로 찾는다. agent 가 준 값은 읽지 않는다
 * @param sha256    카드를 세울 때 읽은 파일의 지문 — 누르기 전에 파일이 바뀌었으면 [적용] 이 거절한다. agent 가 준 값은 읽지 않는다
 * @param test      op test 가 돌릴 미리보기 — {@code schedule}·{@code collectionQuery}
 * @param takeOperator editMapping: 대화하는 사람이 Operator 를 맡는다 — 다른 계정은 적을 수 없어 이름이 아니라 참·거짓이다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CodeMappingCardArgs(String op, String columnHint, String newColumnHint, String description,
                                  List<String> combinedColumns, String collectionQuery, String schedule,
                                  List<Value> values, String file, Boolean deleteMissing,
                                  String name, String codeValue, String newName, String newCodeValue,
                                  Boolean allowDuplicateName, Boolean confirm, String sessionId, String sha256,
                                  String folderId, List<String> itemIds, String test, Boolean takeOperator) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Value(String name, String codeValue) {
    }

    public static CodeMappingCardArgs collect(String columnHint) {
        return new CodeMappingCardArgs("collect", columnHint, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null);
    }

    public static CodeMappingCardArgs importFile(String file, boolean deleteMissing, String sessionId, String sha256) {
        return new CodeMappingCardArgs("import", null, null, null, null, null, null, null, file, deleteMissing, null,
                null, null, null, null, null, sessionId, sha256, null, null, null, null);
    }

    public static CodeMappingCardArgs folder(String op, String name, String folderId, List<String> itemIds) {
        return new CodeMappingCardArgs(op, null, null, null, null, null, null, null, null, null, name, null, null,
                null, null, null, null, null, folderId, itemIds, null, null);
    }
}
