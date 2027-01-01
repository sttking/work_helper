package com.daquv.quvi.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.report.ReportEndpointWrites;
import com.daquv.quvi.service.report.ReportEndpointWrites.Place;

import lombok.RequiredArgsConstructor;

/**
 * 보고서 화면의 {@code quvi.write} — 저장본·초안의 문서가 품은 쓰기 Data Endpoint 를 부른다. 쓰기의 줄은 service 가 남긴다.
 */
@RestController
@RequiredArgsConstructor
public class ReportEndpointWriteController {

    private static final int MAX_VALUES = 20;

    private final ReportEndpointWrites writes;

    @PostMapping("/report/{id}/endpoint-writes/{endpointId}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> reportCall(@PathVariable("id") String id,
                                                                           @PathVariable("endpointId") String endpointId,
                                                                           @RequestBody(required = false) Map<String, Object> body) {
        Map<String, String> params = paramsOf(body);
        return ResponseEntity.ok(SuccessResponse.success(writes.call(Place.REPORT, id, endpointId, params,
                AuthContext.getCurrentUserId())));
    }

    @PostMapping("/canvas/drafts/{draftId}/endpoint-writes/{endpointId}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> draftCall(@PathVariable("draftId") String draftId,
                                                                          @PathVariable("endpointId") String endpointId,
                                                                          @RequestBody(required = false) Map<String, Object> body) {
        Map<String, String> params = paramsOf(body);
        return ResponseEntity.ok(SuccessResponse.success(writes.call(Place.DRAFT, draftId, endpointId, params,
                AuthContext.getCurrentUserId())));
    }

    // 값은 이름 → 글자·숫자만 받는다. 무엇을 받는지는 그 endpoint 의 선언이 가른다(CR-I4).
    private static Map<String, String> paramsOf(Map<String, Object> body) {
        Object raw = body == null ? null : body.get("params");
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null) {
            return out;
        }
        if (!(raw instanceof Map<?, ?> map) || map.size() > MAX_VALUES) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "params must be an object of at most " + MAX_VALUES + " names to texts or numbers");
        }
        for (Map.Entry<?, ?> e : map.entrySet()) {
            Object v = e.getValue();
            if (!(e.getKey() instanceof String name) || !(v instanceof String || v instanceof Number)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "params must be an object of names to texts or numbers");
            }
            out.put(name, String.valueOf(v));
        }
        return out;
    }
}
