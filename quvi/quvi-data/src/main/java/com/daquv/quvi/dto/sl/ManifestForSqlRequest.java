package com.daquv.quvi.dto.sl;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code POST /semantic-layer/manifest-for-sql} 요청 본문.
 *
 * <p>dbConnection / version / dialect 는 클라이언트가 넘기지 않는다 — 서버가 인증된 user(AuthContext)
 * 의 Setting → DbSource → main version 으로 해소한다(Nl2sqlController 와 동일 패턴).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ManifestForSqlRequest {

    /** 관련 semantic layer 를 찾을 대상 SQL (예: 실행에 실패해 수정하려는 SQL). */
    @NotBlank
    private String sql;

    /** 반환 범위. null 이면 {@link SemanticScope#MINIMAL}. */
    private SemanticScope scope;
}
