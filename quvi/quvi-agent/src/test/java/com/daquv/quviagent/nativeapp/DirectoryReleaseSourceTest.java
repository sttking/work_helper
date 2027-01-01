package com.daquv.quviagent.nativeapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.nativeapp.AssetOpener.Opened;
import com.daquv.quviagent.nativeapp.Release.ReleaseFile;

/**
 * boundary — what an operator puts in the release directory is what the desktop app screen and the app's update read: a
 * folder per version, its files as they are; nothing outside the directory is ever listed or opened.
 *
 * Rule: SHL-C5, SHL-C6
 */
class DirectoryReleaseSourceTest {

    @TempDir
    Path dir;

    private DirectoryReleaseSource source() {
        return new DirectoryReleaseSource(new NativeAppSettings("", null, null, null, dir.toString(), null));
    }

    private Path put(String folder, String name, String content) throws IOException {
        Files.createDirectories(dir.resolve(folder));
        return Files.writeString(dir.resolve(folder).resolve(name), content);
    }

    private static String read(Opened o) throws IOException {
        try (o) {
            return new String(o.body().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void aFolderIsAReleaseNamedByItsVersionWithOrWithoutTheTagPrefix() throws IOException {
        put("1.2.0", "App-Setup-1.2.0.exe", "exe");
        put("native-v1.3.0", "latest.yml", "version: 1.3.0");
        put("mobile-v2.0.0", "quring-2.0.0.apk", "apk");
        Files.writeString(dir.resolve("README.txt"), "not a release");

        List<Release> releases = source().releases();

        assertThat(releases).extracting(Release::version).containsExactlyInAnyOrder("1.2.0", "1.3.0", "mobile-v2.0.0");
        assertThat(releases.stream().filter(r -> r.version().equals("1.2.0")).findFirst().orElseThrow().files())
                .extracting(ReleaseFile::name, ReleaseFile::size).containsExactly(org.assertj.core.groups.Tuple.tuple("App-Setup-1.2.0.exe", 3L));
    }

    @Test
    void anEmptyDirectoryIsNoReleaseAndAMissingOneIsAnError() throws IOException {
        assertThat(source().releases()).isEmpty();

        assertThatThrownBy(() -> new DirectoryReleaseSource(new NativeAppSettings("", null, null, null, dir.resolve("nope").toString(), null))
                .releases()).isInstanceOf(IOException.class);
    }

    @Test
    void aFileIsOpenedWholeOrByOneRange() throws IOException {
        put("1.0.0", "a.exe", "0123456789");
        DirectoryReleaseSource source = source();

        Opened whole = source.open("1.0.0/a.exe", null);
        assertThat(whole.status()).isEqualTo(200);
        assertThat(whole.headers()).containsEntry("content-length", "10").containsEntry("accept-ranges", "bytes");
        assertThat(read(whole)).isEqualTo("0123456789");

        Opened part = source.open("1.0.0/a.exe", "bytes=2-4");
        assertThat(part.status()).isEqualTo(206);
        assertThat(part.headers()).containsEntry("content-range", "bytes 2-4/10").containsEntry("content-length", "3");
        assertThat(read(part)).isEqualTo("234");

        assertThat(read(source.open("1.0.0/a.exe", "bytes=7-"))).isEqualTo("789");
        assertThat(read(source.open("1.0.0/a.exe", "bytes=-2"))).isEqualTo("89");
    }

    @Test
    void aRangeOutsideTheFileIs416AndSeveralRangesGiveTheWholeFile() throws IOException {
        put("1.0.0", "a.exe", "0123456789");

        Opened outside = source().open("1.0.0/a.exe", "bytes=20-30");
        assertThat(outside.status()).isEqualTo(416);
        assertThat(outside.headers()).containsEntry("content-range", "bytes */10");

        Opened several = source().open("1.0.0/a.exe", "bytes=0-1, 4-5");
        assertThat(several.status()).isEqualTo(200);
        assertThat(read(several)).isEqualTo("0123456789");
    }

    @Test
    void nothingOutsideTheDirectoryIsListedOrOpened() throws IOException {
        Path outside = Files.createTempFile("secret", ".txt");
        try {
            Files.writeString(outside, "secret");
            put("1.0.0", "a.exe", "x");
            Files.createSymbolicLink(dir.resolve("1.0.0").resolve("link.exe"), outside);
            Path other = Files.createTempDirectory("other");
            Files.writeString(other.resolve("b.exe"), "b");
            Files.createSymbolicLink(dir.resolve("9.9.9"), other);

            List<ReleaseFile> listed = source().releases().stream().filter(r -> r.version().equals("1.0.0")).findFirst().orElseThrow().files();

            assertThat(listed).extracting(ReleaseFile::name).containsExactly("a.exe");
            for (String handle : new String[] {"1.0.0/link.exe", "1.0.0/../../etc/passwd", "../a.exe", "1.0.0/../1.0.0/a.exe/", "a.exe", "/etc/passwd", "1.0.0/"}) {
                assertThatThrownBy(() -> source().open(handle, null)).as(handle).isInstanceOf(IOException.class);
            }
        } finally {
            Files.deleteIfExists(outside);
        }
    }
}
