package com.daquv.quvi.dto.setup;

import com.daquv.quvi.entity.DbType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 첫 DB Source 를 붙이겠다는 요청. 한 번에 <b>DbSource 생성 · Universe 조립 · 자기 배정</b>이
 * 함께 일어난다 — 셋을 화면에서 갈라 물으면, 중간에서 멈춘 사람은 "연결은 있는데 아무도 안 쓰는"
 * 고아 소스를 남긴다.
 *
 * <p>{@code connectionType} 은 받지 않는다 — 첫 연결은 언제나 직결(JDBC)이다. gateway 위임은
 * 배포 토폴로지의 결정이라 첫 이용자가 고를 값이 아니다.
 *
 * @param schemaName 비우면 드라이버 기본 스키마를 쓴다.
 * @param sid        Oracle 전용. 비우면 Service Name 형태로 조립된다.
 */
public record DataSourceSetupRequest(
        @NotBlank @Size(max = 100) String universeName,
        @NotNull DbType dbType,
        String host,
        Integer port,
        String databaseName,
        String schemaName,
        String sid,
        String dbUserId,
        String dbUserPw) {

    @Override
    public String toString() {
        return "DataSourceSetupRequest[universeName=" + universeName + ", dbType=" + dbType + ", host=" + host
                + ", port=" + port + ", databaseName=" + databaseName + ", schemaName=" + schemaName + ", sid=" + sid
                + ", dbUserId=" + dbUserId + "]";
    }
}
