package com.daquv.quvi.dto.listfolder;

/** 폴더 만들기·이름 바꾸기는 {@code name}, 넣기·빼기는 {@code itemId}·{@code folderId}(비우면 폴더에서 뺀다)를 싣는다. */
public record ListFolderRequest(String name, String itemId, String folderId) {
}
