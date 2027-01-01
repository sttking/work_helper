package com.daquv.quvi.service.sql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — CSV 내려받기는 쓴 줄을 힙이 아니라 임시 파일에 두고, 완성하든 버리든 그 파일을 남기지 않는다.
 *
 * <p>임시 파일 자리는 JVM 에 하나라 다른 시험이 같은 때 CSV 를 쓰면 센 파일이 섞인다 — 그래서 {@code @Isolated}.
 */
@Isolated
@DisplayName("CSV writer 는 줄을 임시 파일에 쓰고 끝나면 지운다")
class TableExportCsvSpillTest {

    private static final int ROWS = 20_000;

    @Test
    @DisplayName("행을 쓰는 동안 줄은 임시 파일에 있고, finish(out) 뒤에는 파일이 없고 응답에 전부 흐른다")
    void rowsGoToTempFileAndFinishRemovesIt() throws Exception {
        Set<Path> before = exportTempFiles();
        TableExportWriter writer = TableExportWriter.of("csv", "t");
        writer.onHeader(List.of(new ColumnHeader("N", ColumnType.INTEGER), new ColumnHeader("V", ColumnType.VARCHAR)));
        writer.onBatch(rows());

        Set<Path> spilled = exportTempFiles();
        spilled.removeAll(before);
        assertThat(spilled).hasSize(1);
        assertThat(Files.size(spilled.iterator().next())).isPositive();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writer.finish(out);

        String csv = out.toString(StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿N,V\r\n0,v0\r\n").endsWith((ROWS - 1) + ",v" + (ROWS - 1) + "\r\n");
        assertThat(csv.split("\r\n")).hasSize(ROWS + 1);
        assertThat(exportTempFiles()).isEqualTo(before);
    }

    @Test
    @DisplayName("finish() 와 discard() 도 임시 파일을 남기지 않는다")
    void finishBytesAndDiscardRemoveTempFile() throws Exception {
        Set<Path> before = exportTempFiles();

        TableExportWriter finished = TableExportWriter.of("csv", "t");
        finished.onBatch(rows());
        assertThat(new String(finished.finish(), StandardCharsets.UTF_8)).startsWith("﻿0,v0\r\n");

        TableExportWriter discarded = TableExportWriter.of("csv", "t");
        discarded.onBatch(rows());
        discarded.discard();

        assertThat(exportTempFiles()).isEqualTo(before);
    }

    private static List<Object[]> rows() {
        List<Object[]> rows = new ArrayList<>(ROWS);
        for (int i = 0; i < ROWS; i++) {
            rows.add(new Object[]{i, "v" + i});
        }
        return rows;
    }

    private static Set<Path> exportTempFiles() throws IOException {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return new HashSet<>(files.filter(p -> {
                String name = p.getFileName().toString();
                return name.startsWith("quvi-export-") && name.endsWith(".csv");
            }).toList());
        }
    }
}
