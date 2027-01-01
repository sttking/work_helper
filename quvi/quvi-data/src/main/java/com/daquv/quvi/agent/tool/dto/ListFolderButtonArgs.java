package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * EditResources 의 목록 폴더 버튼의 values — createFolder·renameFolder 는 name, placeInFolder 는 itemIds·folderId 를 읽는다.
 *
 * @param folderId 비우면 폴더에서 뺀다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ListFolderButtonArgs(String name, List<String> itemIds, String folderId) {
}
