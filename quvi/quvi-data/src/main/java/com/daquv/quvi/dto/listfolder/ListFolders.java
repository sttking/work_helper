package com.daquv.quvi.dto.listfolder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 운영 목록 하나의 폴더 — Universe 마다 하나다. 그 Universe 의 운영자 모두가 같은 폴더를 본다.
 *
 * @param folders 화면에 서는 순서(만든 순서)
 * @param assign  항목 id → folderId. 폴더에 넣지 않은 항목은 없다
 */
public record ListFolders(List<Folder> folders, Map<String, String> assign) {

    public static ListFolders empty() {
        return new ListFolders(new ArrayList<>(), new LinkedHashMap<>());
    }

    /** 고쳐 쓸 수 있는 사본 — 저장본에서 읽은 null 칸도 빈 것으로 편다. */
    public ListFolders mutableCopy() {
        return new ListFolders(folders == null ? new ArrayList<>() : new ArrayList<>(folders),
                assign == null ? new LinkedHashMap<>() : new LinkedHashMap<>(assign));
    }

    public record Folder(String id, String name) {
    }
}
