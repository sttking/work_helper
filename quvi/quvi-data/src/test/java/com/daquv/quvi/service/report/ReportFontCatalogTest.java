package com.daquv.quvi.service.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 배포 글꼴은 낱 파일이면 파일 이름에서 이름·굵기를, 웹용 묶음 폴더면 그 CSS 의 @font-face 를 읽고, 보고서 문서가 {@code font-family} 로 부른 글꼴만
 * {@code @font-face} 로 실린다. 기본 글꼴로 걸리지 않는다 — 부르지 않은 문서에는 아무것도 붙지 않는다.
 */
class ReportFontCatalogTest {

    @TempDir
    Path dir;

    @Test
    void fileNameGivesFamilyAndWeight_andUnknownFilesAreSkipped() throws IOException {
        touch("KRA-Bold.woff2");
        touch("KRA-Regular.woff2");
        touch("KRA-LightItalic.otf");
        touch("Plain.ttf");
        touch("notes.txt");
        touch("Bad'Name.woff");

        ReportFontCatalog catalog = new ReportFontCatalog(dir.toString());

        assertThat(catalog.faces()).extracting(ReportFontCatalog.Face::file)
                .containsExactly("KRA-Bold.woff2", "KRA-LightItalic.otf", "KRA-Regular.woff2", "Plain.ttf");
        assertThat(catalog.faces()).filteredOn(f -> f.file().equals("KRA-LightItalic.otf")).singleElement()
                .satisfies(f -> {
                    assertThat(f.family()).isEqualTo("KRA");
                    assertThat(f.weight()).isEqualTo(300);
                    assertThat(f.italic()).isTrue();
                    assertThat(f.format()).isEqualTo("opentype");
                });
        assertThat(catalog.families()).containsExactly("KRA", "Plain");
    }

    @Test
    void onlyFamiliesTheDocumentCallsAreEmbedded() throws IOException {
        touch("KRA-Bold.woff2");
        touch("Other.woff2");
        ReportFontCatalog catalog = new ReportFontCatalog(dir.toString());

        String css = catalog.facesFor("<style>.title{font-family:'kra', sans-serif;font-weight:700}</style>");

        assertThat(css).contains("font-family:'KRA'").contains("font-weight:700")
                .contains("data:font/woff2;base64,").doesNotContain("'Other'");
        assertThat(catalog.facesFor("<p style=\"color:red\">no font named</p>")).isEmpty();
    }

    @Test
    void namesAloneDecideTheFaces_whateverTheDocumentAroundThem() throws IOException {
        touch("KRA-Bold.woff2");
        touch("Other.woff2");
        ReportFontCatalog catalog = new ReportFontCatalog(dir.toString());

        assertThat(catalog.facesForFamilies(List.of("kra")))
                .isEqualTo(catalog.facesFor("<style>.title{font-family:'KRA', sans-serif}</style>"))
                .contains("font-family:'KRA'").doesNotContain("'Other'");
        assertThat(catalog.facesForFamilies(List.of("Other", "KRA")))
                .isEqualTo(catalog.facesForFamilies(List.of("KRA", "Other")));
        assertThat(catalog.facesForFamilies(List.of("serif"))).isEmpty();
        assertThat(catalog.facesForFamilies(List.of())).isEmpty();
    }

    @Test
    void namesAreReadInEveryQuotingAndInStyleAttributes() {
        assertThat(ReportFontCatalog.calledFamilies("<style>h1{font-family:\"KRA Serif\", serif}</style>"))
                .contains("kra serif", "serif");
        assertThat(ReportFontCatalog.calledFamilies("<p style=\"font-family:KRA\" class=\"x\">t</p>"))
                .containsExactly("kra");
        assertThat(ReportFontCatalog.calledFamilies("<p style='font-family:\"KRA\"'>t</p>")).containsExactly("kra");
        assertThat(ReportFontCatalog.calledFamilies("<style>.a{font-family: KRA !important;}</style>"))
                .containsExactly("kra");
    }

    @Test
    void aWebBundleFolderIsOneFont_itsCssKeepsRangesAndEveryFileBecomesADataUrl() throws IOException {
        Path bundle = Files.createDirectories(dir.resolve("pretendard/woff2"));
        Files.write(bundle.resolve("a.woff2"), new byte[] {1});
        Files.write(bundle.resolve("b.woff2"), new byte[] {2});
        Files.writeString(dir.resolve("pretendard/pretendard.css"), """
                /* license */
                @import url(https://cdn.example.com/x.css);
                @font-face { font-family: 'Pretendard Variable'; font-weight: 45 920;
                  src: url(./woff2/a.woff2) format('woff2-variations'); unicode-range: U+AC00-D7A3; }
                @font-face { font-family: 'Pretendard Variable'; font-weight: 45 920;
                  src: url("woff2/b.woff2?v=1") format('woff2-variations'); unicode-range: U+0000-00FF; }
                @font-face { font-family: 'Pretendard Variable'; src: url(../outside.woff2); }
                """);
        Files.write(dir.resolve("outside.woff2"), new byte[] {3});
        ReportFontCatalog catalog = new ReportFontCatalog(dir.toString());

        assertThat(catalog.families()).contains("Pretendard Variable");
        String css = catalog.facesFor("<style>h1{font-family:\"Pretendard Variable\"}</style>");

        assertThat(css).contains("unicode-range: U+AC00-D7A3").contains("unicode-range: U+0000-00FF")
                .contains("font-weight: 45 920").contains("format('woff2-variations')")
                .contains("url(data:font/woff2;base64,AQ==)").contains("url(data:font/woff2;base64,Ag==)")
                .doesNotContain("@import").doesNotContain("license").doesNotContain("outside")
                .doesNotContain("./woff2/");
        assertThat(css.split("@font-face", -1)).hasSize(3);
        assertThat(catalog.facesFor("<style>h1{font-family:KRA}</style>")).isEmpty();
    }

    @Test
    void aBundleUnpackedFlatIntoTheFontsFolderWorksToo_andItsPiecesAreNotSingleFonts() throws IOException {
        Files.write(dir.resolve("Pv.subset.0.woff2"), new byte[] {1});
        Files.write(dir.resolve("Pv.subset.1.woff2"), new byte[] {2});
        Files.writeString(dir.resolve("pv.css"), """
                @font-face { font-family: 'Pv'; src: url(./woff2-dynamic-subset/Pv.subset.0.woff2); unicode-range: U+AC00; }
                @font-face { font-family: 'Pv'; src: url(./woff2-dynamic-subset/Pv.subset.1.woff2); unicode-range: U+0041; }
                """);
        touch("KRA-Bold.woff2");
        ReportFontCatalog catalog = new ReportFontCatalog(dir.toString());

        assertThat(catalog.families()).containsExactly("KRA", "Pv");
        assertThat(catalog.facesFor("<style>p{font-family:Pv}</style>"))
                .contains("base64,AQ==").contains("base64,Ag==").contains("U+AC00").contains("U+0041");
    }

    @Test
    void aMissingFolderMeansNoFonts() {
        ReportFontCatalog catalog = new ReportFontCatalog(dir.resolve("absent").toString());

        assertThat(catalog.families()).isEmpty();
        assertThat(catalog.facesFor("<style>body{font-family:KRA}</style>")).isEmpty();
    }

    private void touch(String name) throws IOException {
        Files.write(dir.resolve(name), new byte[] {1, 2, 3});
    }
}
