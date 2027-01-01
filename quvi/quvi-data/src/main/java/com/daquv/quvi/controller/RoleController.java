package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.auth.RoleInfo;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.user.UserRoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;

/**
 * 역할 목록. 역할은 제품이 정한 고정 목록이고, 누가 어느 역할을 갖는지와 IdP 매핑은 quring 이 정한다.
 */
@RestController
@RequestMapping("/roles")
@RequiredArgsConstructor
public class RoleController {

    private final UserRoleService userRoleService;

    @GetMapping
    @PreAuthorize("hasRole('CONSOLE')")
    public ResponseEntity<SuccessResponse<List<RoleInfo>>> list() {
        return ResponseEntity.ok(SuccessResponse.success(Arrays.stream(QuviRole.values())
                .map(r -> new RoleInfo(r.name(), r.isDeploymentWide(), r.isIdpGrantable(),
                        userRoleService.countHolders(r), r.implied().stream().map(Enum::name).toList()))
                .toList()));
    }
}
