package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Purpose: incident — 2026-10-29 (#2551) DB Source 의 자격증명 칸(BigQuery 서비스 계정 key·Snowflake 키 파일)이 host 의 어느
 * 파일이든 읽어, 제품 자신의 서비스 계정 key 로 질의를 돌리거나 오류 문구(경로·예외 종류)로 파일이 있는지 알아낼 수 있었다.
 */
class DbSourceKeyFilesTest {

    @TempDir
    Path tempDir;

    @Test
    void aFileInsideTheKeyFolderIsReadByNameOrByAbsolutePath() throws IOException {
        Path keyDir = Files.createDirectories(tempDir.resolve("db-source"));
        Path key = Files.writeString(keyDir.resolve("bq.json"), "{\"type\":\"service_account\"}");

        assertThat(new String(DbSourceKeyFiles.read("bq.json", keyDir), StandardCharsets.UTF_8))
                .isEqualTo("{\"type\":\"service_account\"}");
        assertThat(DbSourceKeyFiles.read(" " + key + " ", keyDir)).isEqualTo(Files.readAllBytes(key));
    }

    @Test
    void aFileOutsideTheKeyFolderIsRefusedWithoutReadingIt() throws IOException {
        Path keyDir = Files.createDirectories(tempDir.resolve("db-source"));
        Path productKey = Files.writeString(tempDir.resolve("product_service_account.json"), "{}");

        for (String slot : new String[] {productKey.toString(), "../product_service_account.json",
                "nested/../../product_service_account.json"}) {
            assertThatThrownBy(() -> DbSourceKeyFiles.read(slot, keyDir))
                    .as(slot)
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("DB Source 키 폴더")
                    .hasMessageNotContaining(tempDir.toString());
        }
    }

    @Test
    void aSymlinkInsideTheKeyFolderThatLeadsOutIsRefused() throws IOException {
        Path keyDir = Files.createDirectories(tempDir.resolve("db-source"));
        Path productKey = Files.writeString(tempDir.resolve("product_service_account.json"), "{}");
        Path link = keyDir.resolve("link.json");
        try {
            Files.createSymbolicLink(link, productKey);
        } catch (UnsupportedOperationException | IOException e) {
            assumeTrue(false, "symlink 를 만들 수 없는 파일 시스템");
        }

        assertThatThrownBy(() -> DbSourceKeyFiles.read("link.json", keyDir))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("DB Source 키 폴더")
                .hasMessageNotContaining(tempDir.toString());
    }

    @Test
    void aMissingFileAndAnUnreadableOneFailAlikeWithoutPathOrExceptionType() throws IOException {
        Path keyDir = Files.createDirectories(tempDir.resolve("db-source"));
        // 디렉터리는 있기는 하지만 파일로 읽히지 않는다 — root 로 도는 CI 에서 권한으로는 재현되지 않는다
        Files.createDirectories(keyDir.resolve("dir.json"));

        BusinessException missing = catchRead("missing.json", keyDir);
        BusinessException unreadable = catchRead("dir.json", keyDir);

        assertThat(missing.getMessage()).isEqualTo(unreadable.getMessage())
                .doesNotContain(tempDir.toString())
                .doesNotContain("Exception");
    }

    private static BusinessException catchRead(String slot, Path keyDir) {
        try {
            DbSourceKeyFiles.read(slot, keyDir);
        } catch (BusinessException e) {
            return e;
        }
        throw new AssertionError("거절되지 않았다: " + slot);
    }
}
