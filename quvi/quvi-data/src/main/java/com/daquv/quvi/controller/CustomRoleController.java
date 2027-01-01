package com.daquv.quvi.controller;

import com.daquv.quvi.dto.approval.CustomRoleMemberView;
import com.daquv.quvi.dto.approval.CustomRoleView;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.approval.CustomRoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 읽기뿐이다 — Custom Role 을 만들고 주는 일은 quring 이 한다. */
@RestController
@RequestMapping("/custom-roles")
@RequiredArgsConstructor
public class CustomRoleController {

    private final CustomRoleService service;

    @GetMapping
    public ResponseEntity<SuccessResponse<List<CustomRoleView>>> list() {
        return ResponseEntity.ok(SuccessResponse.success(service.list()));
    }

    @GetMapping("/{id}/members")
    public ResponseEntity<SuccessResponse<List<CustomRoleMemberView>>> members(@PathVariable Long id) {
        return ResponseEntity.ok(SuccessResponse.success(service.members(id)));
    }
}
