package com.daquv.quviagent.license;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — quring-agent 와 quvi-data 는 같은 공급자 공개키로 License 를 검증한다. 한쪽 키만 바뀌면 같은 .env 의 License 로
 *          한 컴포넌트만 기동한다.
 */
class SameSupplierKeyAsQuviDataTest {

    private static final Path KEY = Path.of("src", "main", "resources", "keys", "daquv-signing-mldsa65.pub");

    @Test
    void theShippedPublicKeyIsQuviDatas() throws Exception {
        assertThat(Files.readString(KEY).strip())
                .isEqualTo(Files.readString(Path.of("..", "quvi-data").resolve(KEY)).strip());
    }
}
