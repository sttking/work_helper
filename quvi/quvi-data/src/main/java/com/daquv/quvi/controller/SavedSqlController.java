package com.daquv.quvi.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.savedsql.SavedSqlService;

import lombok.RequiredArgsConstructor;

/**
 * DB 화면에서 사용자가 저장한 SQL.
 *
 * <p>{@code /sql-bookmark} 와 저장소는 같지만 표면은 분리한다 — 저쪽 엔드포인트는 source 를 가리지
 * 않아 보고서가 만든 dataset 바인딩까지 닿는다.
 */
@RestController
@RequestMapping("/saved-sql")
@RequiredArgsConstructor
public class SavedSqlController {

    private final SavedSqlService savedSqlService;

    @GetMapping
    public ResponseEntity<SuccessResponse<List<SavedSqlResponse>>> list() {
        return ResponseEntity.ok(SuccessResponse.success(
                savedSqlService.list(AuthContext.getCurrentUserId())));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<SavedSqlResponse>> save(
            @RequestBody SavedSqlSaveRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                savedSqlService.save(request, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/{id}")
    public ResponseEntity<SuccessResponse<SavedSqlResponse>> update(
            @PathVariable("id") Long id, @RequestBody SavedSqlSaveRequest request) {
        return ResponseEntity.ok(SuccessResponse.success(
                savedSqlService.update(id, request, AuthContext.getCurrentUserId())));
    }

    /** Universe 전체에 연다 — 운영자만. 소유자가 아닌 저장물은 없는 것과 같다. */
    @PostMapping("/{id}/share")
    public ResponseEntity<SuccessResponse<SavedSqlResponse>> share(@PathVariable("id") Long id) {
        return ResponseEntity.ok(SuccessResponse.success(
                savedSqlService.share(id, AuthContext.getCurrentUserId())));
    }

    /** 공용 목록에서 내린다. 소유자 외에 그 Universe 의 운영자도 부를 수 있다. */
    @PostMapping("/{id}/unshare")
    public ResponseEntity<SuccessResponse<SavedSqlResponse>> unshare(@PathVariable("id") Long id) {
        return ResponseEntity.ok(SuccessResponse.success(
                savedSqlService.unshare(id, AuthContext.getCurrentUserId())));
    }

    @PostMapping("/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(@PathVariable("id") Long id) {
        savedSqlService.delete(id, AuthContext.getCurrentUserId());
        return ResponseEntity.ok(SuccessResponse.success());
    }
}
