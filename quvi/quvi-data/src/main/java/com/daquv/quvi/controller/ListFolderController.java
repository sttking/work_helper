package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.listfolder.ListFolderRequest;
import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.service.listfolder.FolderedList;
import com.daquv.quvi.service.listfolder.ListFolderScopes;
import com.daquv.quvi.service.listfolder.ListFolderService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 목록 폴더의 공통 문 — 목록마다 누가 읽고 고치는지는 {@link ListFolderScopes} 가 정한다. 모든 쓰기는 읽기와 같은 전체를 돌려준다 —
 * 화면이 그것으로 다시 그린다.
 */
@RestController
@RequestMapping("/list-folders")
@RequiredArgsConstructor
public class ListFolderController {

    private final ListFolderService folders;
    private final ListFolderScopes scopes;

    @GetMapping("/{list}")
    public ResponseEntity<SuccessResponse<ListFolders>> view(@PathVariable("list") String list) {
        return ok(folders.view(scope(list, false)));
    }

    @PostMapping("/{list}")
    public ResponseEntity<SuccessResponse<ListFolders>> create(@PathVariable("list") String list,
                                                               @RequestBody ListFolderRequest request) {
        return ok(folders.create(scope(list, true), request.name()));
    }

    @PostMapping("/{list}/assign")
    public ResponseEntity<SuccessResponse<ListFolders>> assign(@PathVariable("list") String list,
                                                               @RequestBody ListFolderRequest request) {
        return ok(folders.assign(scope(list, true), request.itemId(), request.folderId()));
    }

    @PostMapping("/{list}/{folderId}")
    public ResponseEntity<SuccessResponse<ListFolders>> rename(@PathVariable("list") String list,
                                                               @PathVariable("folderId") String folderId,
                                                               @RequestBody ListFolderRequest request) {
        return ok(folders.rename(scope(list, true), folderId, request.name()));
    }

    @PostMapping("/{list}/{folderId}/delete")
    public ResponseEntity<SuccessResponse<ListFolders>> delete(@PathVariable("list") String list,
                                                               @PathVariable("folderId") String folderId) {
        return ok(folders.delete(scope(list, true), folderId));
    }

    private ListFolderService.Scope scope(String list, boolean write) {
        return scopes.scopeOf(FolderedList.ofPath(list), AuthContext.getCurrentUserId(), write);
    }

    private static ResponseEntity<SuccessResponse<ListFolders>> ok(ListFolders body) {
        return ResponseEntity.ok(SuccessResponse.success(body));
    }
}
