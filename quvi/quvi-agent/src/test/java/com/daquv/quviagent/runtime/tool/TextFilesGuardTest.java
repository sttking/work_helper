package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Purpose: boundary — a csv or tsv the shell wrote is guarded without being read whole, whatever its size: the BOM, the encoding
 * a Korean Excel saves in, cells that would run as formulas, and a file already guarded left alone.
 *
 * Rule: SBX-I11
 */
class TextFilesGuardTest {

    @TempDir
    Path dir;

    private String guarded(byte[] content, String ext) throws Exception {
        Path to = dir.resolve("out");
        Files.deleteIfExists(to);
        return TextFiles.guard(Files.write(dir.resolve("in"), content), ext, to) ? Files.readString(to) : null;
    }

    @Test
    void theBomAndTheFormulaGuardArePutInAndQuotesSurvive() throws Exception {
        assertThat(guarded("a,b\n1,\"x, y\"\n".getBytes(StandardCharsets.UTF_8), "csv")).isEqualTo("\uFEFFa,b\n1,\"x, y\"\n");
        assertThat(guarded("a,b\n=1+1,\"x, y\"\n".getBytes(StandardCharsets.UTF_8), "csv"))
                .isEqualTo("\uFEFFa,b\r\n'=1+1,\"x, y\"\r\n");
        assertThat(guarded("a\t@b\n".getBytes(StandardCharsets.UTF_8), "tsv")).isEqualTo("\uFEFFa\t'@b\r\n");
    }

    @Test
    void koreanSavedWithoutUnicodeIsReadAsItIs_andOneAlreadyGuardedIsLeftAlone() throws Exception {
        assertThat(guarded("이름,값\n똠,1\n".getBytes(Charset.forName("MS949")), "csv")).isEqualTo("\uFEFF이름,값\n똠,1\n");
        assertThat(guarded("\uFEFF이름,값\n'=1,2\n".getBytes(StandardCharsets.UTF_8), "csv")).isNull();
    }
}
