package com.daquv.quvi.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.attribute.AttributeMappingDto;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.sql.access.AttributeMappingService;

import lombok.RequiredArgsConstructor;

/**
 * 속성 이름 매핑 — 읽기는 Universe Admin·System Admin, 쓰기는 System Admin 만이다.
 *
 * <p>읽기까지 막는 이유: 이 표는 고객사 IdP 가 어떤 속성을 내보내는지를 그대로 드러낸다. 값은 없지만
 * 이름만으로도 권한 축이 무엇인지가 보인다.
 */
@RestController
@RequestMapping("/attribute-mapping")
@RequiredArgsConstructor
public class AttributeMappingController {

    private final AttributeMappingService attributeMappingService;

    @GetMapping
    public ResponseEntity<SuccessResponse<AttributeMappingDto>> current() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(attributeMappingService.current()));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<AttributeMappingDto>> save(
            @RequestBody AttributeMappingDto body) {
        // 배포에 하나뿐이라 모든 Universe 의 Access Rule·Assignment Condition·IdP role mapping 이 이 이름을 읽는다 —
        // Universe Admin 에게 열면 자기 Universe 밖의 행 범위와 역할 부여를 바꾼다.
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ResponseEntity.ok(SuccessResponse.success(attributeMappingService.save(body)));
    }
}
