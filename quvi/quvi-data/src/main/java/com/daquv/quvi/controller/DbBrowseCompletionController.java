package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.dbbrowse.CompletionCatalogDto;
import com.daquv.quvi.dto.dbbrowse.CompletionCodesDto;
import com.daquv.quvi.dto.dbbrowse.CompletionColumnsDto;
import com.daquv.quvi.service.dbbrowse.DbBrowseCompletionService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * SQL 편집기 자동완성 — {@link DbBrowseController} 와 같은 고객 표면이고 소스 지목 규칙도 같다
 * (binding 으로만, Universe 대조는 service). 전부 읽기라 편집기가 입력 중에 불러도 부작용이 없다.
 */
@RestController
@RequestMapping("/db-browse")
@RequiredArgsConstructor
public class DbBrowseCompletionController {

    private final DbBrowseCompletionService completionService;
    private final DbBrowseService dbBrowseService;

    @GetMapping("/completion-catalog")
    public ResponseEntity<SuccessResponse<CompletionCatalogDto>> catalog(
            @RequestParam(required = false) Long universeSourceId) {
        return ResponseEntity.ok(SuccessResponse.success(
                completionService.catalog(AuthContext.getCurrentUserId(), universeSourceId)));
    }

    @GetMapping("/completion-columns")
    public ResponseEntity<SuccessResponse<CompletionColumnsDto>> columns(
            @RequestParam List<String> tables,
            @RequestParam(required = false) Long universeSourceId,
            @RequestParam(required = false) String schema) {
        return ResponseEntity.ok(SuccessResponse.success(dbBrowseService.completionColumns(
                AuthContext.getCurrentUserId(), universeSourceId, schema, tables)));
    }

    @GetMapping("/completion-codes")
    public ResponseEntity<SuccessResponse<CompletionCodesDto>> codes(
            @RequestParam String column,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long universeSourceId) {
        return ResponseEntity.ok(SuccessResponse.success(completionService.codes(
                AuthContext.getCurrentUserId(), universeSourceId, column, q)));
    }
}
