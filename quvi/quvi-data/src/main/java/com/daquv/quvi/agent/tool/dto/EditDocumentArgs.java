package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * EditDocument 의 인자 — op 가 없으면 Document 항목 쓰기(name·newName·description·revert), op 가 있으면 Document Query 카드
 * (registerQuery: name·description·sql·universeSourceId, editQuery: id 와 바꿀 칸 — 새 이름은 newName, withdrawQuery·indexQuery: id)
 * 또는 Document Query 목록의 폴더(createFolder: name, renameFolder: folderId·name, deleteFolder: folderId, placeInFolder:
 * itemIds·folderId).
 *
 * @param confirm 확인 카드의 [적용] 만 실행으로 읽는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditDocumentArgs(String op, String name, String newName, String description, Boolean revert, Long id,
                               String sql, Long universeSourceId, Boolean confirm, String folderId,
                               List<String> itemIds) {}
