package com.daquv.quvi.service.eval.spill;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-29(#2551) 채점 spill 파일이 결과 행 원본(민감 컬럼 값 포함)을 평문으로 디스크에 써,
 * 비정상 종료 뒤 다음 기동의 sweep 까지 원본이 남았다. 디스크에는 원본 byte 가 없고, 같은 범위 안에서는 그대로
 * 되읽힌다.
 */
class SpilledRowsAreNotPlaintextOnDiskTest {

    private static final String SECRET = "resident-no-900101-1234567";

    @TempDir
    Path dir;

    @Test
    void spilledFilesDoNotHoldTheRowValuesAndStillReadBack() throws IOException {
        try (SpillScope scope = SpillScope.onDisk(dir, 0, 0)) {
            List<Object[]> rows = scope.newRows();
            for (int i = 0; i < 2_000; i++) {
                rows.add(new Object[]{SECRET + "-" + i, (long) i});
            }
            assertThat(((Spool<?>) rows).onDisk()).isTrue();
            assertThat(rows.get(1_999)[0]).isEqualTo(SECRET + "-1999");

            List<Path> files = spilledFiles();
            assertThat(files).isNotEmpty();
            byte[] needle = SECRET.getBytes(StandardCharsets.UTF_8);
            for (Path f : files) {
                assertThat(indexOf(Files.readAllBytes(f), needle)).as("%s", f).isEqualTo(-1);
            }


            List<Object[]> read = new ArrayList<>();
            rows.forEach(read::add);
            assertThat(read).hasSize(2_000);
            assertThat(read.get(1_234)[0]).isEqualTo(SECRET + "-1234");
            assertThat(read.get(1_234)[1]).isEqualTo(1_234L);
        }
    }

    private List<Path> spilledFiles() throws IOException {
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile).toList();
        }
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }
}
