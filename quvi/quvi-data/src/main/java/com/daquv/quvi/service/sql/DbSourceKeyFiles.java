package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * DB Source 의 자격증명 칸이 가리키는 키 파일(BigQuery 서비스 계정 키·Snowflake 키 파일)을 읽는 단일 입구.
 *
 * <p>읽는 파일은 DB Source 키 폴더 안의 것뿐이다 — 칸에 적힌 값이 host 의 어느 파일이든 읽으면 System Admin 이 제품 자신의
 * 키(LLM provider 서비스 계정 등)로 질의를 돌리거나 파일이 있는지를 오류 문구로 알아낼 수 있다. 그래서 키 폴더는
 * {@code /app/keys} 자체가 아니라 그 아래 하위 폴더이고, 거절·읽기 실패 문구는 경로도 예외 종류도 싣지 않는다.
 */
@Slf4j
public final class DbSourceKeyFiles {

    public static final String DEFAULT_KEY_DIR = "/app/keys/db-source";

    // 풀 조립(JdbcDialectConfig)이 정적이라 설정을 주입받을 자리가 없다 — 기동 시 DbSourceKeyFileConfig 가 한 번 싣는다.
    private static volatile Path keyDir = Path.of(DEFAULT_KEY_DIR);
    private static volatile boolean bigQueryApplicationDefaultAllowed;

    private DbSourceKeyFiles() {}

    /** 기동 시 {@code DbSourceKeyFileConfig} 만 부른다. 이미 만든 풀·client 에는 닿지 않는다. */
    public static void configure(Path dir, boolean allowBigQueryApplicationDefault) {
        keyDir = dir;
        bigQueryApplicationDefaultAllowed = allowBigQueryApplicationDefault;
    }

    /** BigQuery 가 키 파일 없이 이 서버의 Application Default Credentials 로 붙어도 되는지 — 배포가 명시로 켤 때만. */
    static boolean bigQueryApplicationDefaultAllowed() {
        return bigQueryApplicationDefaultAllowed;
    }

    /**
     * 칸의 값(키 폴더 기준 상대 경로, 또는 키 폴더 안의 절대 경로)이 가리키는 파일의 내용.
     * 폴더 밖을 가리키거나 읽지 못하면 {@link BusinessException} — 문구에 경로·예외 종류를 싣지 않는다.
     */
    static byte[] read(String slotValue) {
        return read(slotValue, keyDir);
    }

    static byte[] read(String slotValue, Path dir) {
        Path root = dir.toAbsolutePath().normalize();
        Path candidate;
        try {
            candidate = root.resolve(slotValue.trim()).normalize();
        } catch (InvalidPathException e) {
            throw outsideKeyDir();
        }
        if (!candidate.startsWith(root)) {
            throw outsideKeyDir();
        }
        try {
            // 폴더 안의 symlink 가 밖을 가리키면 이름만으로는 안에 있다 — 실제 경로로 다시 본다.
            Path real = candidate.toRealPath();
            if (!real.startsWith(root.toRealPath())) {
                throw outsideKeyDir();
            }
            return Files.readAllBytes(real);
        } catch (IOException e) {
            log.warn("DB Source 키 파일을 읽지 못했다: {} ({})", candidate, e.getClass().getSimpleName());
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "DB Source 키 폴더에서 그 키 파일을 읽을 수 없습니다 — 파일 이름과 권한을 확인하세요");
        }
    }

    private static BusinessException outsideKeyDir() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "키 파일은 DB Source 키 폴더(QUVI_DB_SOURCE_KEY_DIR — 기본은 KEYS_DIR 아래 db-source) 안에 있어야 합니다"
                        + " — 그 폴더 안의 파일 이름을 적으세요");
    }
}
