package com.daquv.quvi.controller;

import com.daquv.quvi.dto.savedsql.FormatFieldDefinition;
import com.daquv.quvi.dto.savedsql.SavedSqlDetailResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveResponse;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.config.security.AuthContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/sql-bookmark")
@RequiredArgsConstructor
public class SavedSqlBindingController {

    private final SavedSqlBindingService savedSqlBindingService;
    private final FormatFieldResolver formatFieldResolver;

    @PostMapping
    public ResponseEntity<SuccessResponse<SavedSqlBindingSaveResponse>> save(
            @RequestBody SavedSqlBindingSaveRequest request) {
        String userId = AuthContext.getCurrentUserId();
        SavedSqlBindingSaveResponse response = savedSqlBindingService.save(request, userId);
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SuccessResponse<SavedSqlDetailResponse>> getBookmark(
            @PathVariable("id") Long id) {
        String userId = AuthContext.getCurrentUserId();
        SavedSqlDetailResponse response = savedSqlBindingService.getBookmark(id, userId);
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    @GetMapping("/format-fields")
    public ResponseEntity<SuccessResponse<List<FormatFieldDefinition>>> getFormatFieldCatalog() {
        List<FormatFieldDefinition> catalog = formatFieldResolver.getFieldCatalog();
        return ResponseEntity.ok(SuccessResponse.success(catalog));
    }
}
