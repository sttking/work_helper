package com.daquv.quvi;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — JVM 통합 테스트의 schema(ORM 이 만든다)에는 DB FK 가 하나도 없다. 부모 삭제 경로가 자식을
 * 직접 지우는지 보는 검증은 FK 가 없는 상태를 전제하므로, 연관 매핑 하나가 FK 를 내면 빠진 자식 정리가 고아가 아니라
 * 제약 오류로 드러나 그 전제가 조용히 깨진다.
 *
 * Rule: MDV-I7
 */
class EntitySchemaNoForeignKeyTest extends BaseIntegrationTest {

    @Autowired
    private DataSource dataSource;

    @Test
    void theOrmBuiltSchemaHasNoForeignKey() throws Exception {
        List<String> fks = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT TABLE_NAME, CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS "
                   + "WHERE CONSTRAINT_TYPE = 'FOREIGN KEY'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                fks.add(rs.getString("TABLE_NAME") + "." + rs.getString("CONSTRAINT_NAME"));
            }
        }

        assertThat(fks).as("ORM 이 만든 test schema 의 FK 제약").isEmpty();
    }
}
