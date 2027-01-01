package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * boundary — a page is drawn with the pictures, styles and fonts of its own folder, and with nothing from outside it; what is too large
 * for the frame is made smaller before it is left out, and what is left out is counted.
 *
 * Rule: CNM-I27, CW-I26
 */
class PageFolderTest {

    @TempDir
    Path dir;

    private static String data(String type, String body) {
        return "data:" + type + ";base64," + Base64.getEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8));
    }

    private void write(String name, byte[] body) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        Files.write(file, body);
    }

    private void write(String name, String body) throws IOException {
        write(name, body.getBytes(StandardCharsets.UTF_8));
    }

    private PageFolder.Merged merge(String html, String at) {
        return PageFolder.merge(html, at, path -> {
            Path file = dir.resolve(path);
            return Files.isRegularFile(file) ? file : null;
        });
    }

    @Test
    void whatAPageCallsByARelativeAddressIsPlacedInIt_whereverItIsCalled() throws IOException {
        write("img/가 나.png", "P");
        write("img/b.svg", "S");
        write("font/f.woff2", "F");
        write("css/main.css", "@import url('more/x.css') print;\n@font-face{src:url(../font/f.woff2)}");
        write("css/more/x.css", "@import '../main.css';p{background:url(\"../../img/b.svg\")}");

        String out = merge("<link rel=stylesheet href='../css/main.css'>"
                + "<img alt='a' src=\"../img/%EA%B0%80%20%EB%82%98.png\" srcset=\"../img/b.svg 2x\">"
                + "<td background=../img/b.svg style=\"color:red;background:url('../img/b.svg')\">"
                + "<svg><image xlink:href='../img/b.svg'/></svg><a href=\"../img/b.svg\">x</a>", "pages/").html();

        String png = data("image/png", "P");
        String svg = data("image/svg+xml", "S");
        assertThat(out).isEqualTo("<style>@media print{@import '../main.css';p{background:url(\"" + svg + "\")}}\n@font-face{src:url(\""
                + data("font/woff2", "F") + "\")}</style>"
                + "<img alt='a' src=\"" + png + "\">"
                + "<td background=\"" + svg + "\" style=\"color:red;background:url(" + svg + ")\">"
                + "<svg><image xlink:href=\"" + svg + "\"/></svg><a href=\"../img/b.svg\">x</a>");
    }

    @Test
    void aPictureTooLargeForTheFrameIsMadeSmaller_andOneThatCannotBeIsLeftOutAndCounted() throws IOException {
        BufferedImage noise = new BufferedImage(2400, 1800, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(7);
        for (int y = 0; y < noise.getHeight(); y++) {
            for (int x = 0; x < noise.getWidth(); x++) {
                noise.setRGB(x, y, random.nextInt());
            }
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(noise, "png", png);
        write("big.png", png.toByteArray());

        PageFolder.Merged photo = merge("<img src=big.png>", "");
        assertThat(photo.leftOut()).isZero();
        assertThat(photo.html()).startsWith("<img src=\"data:image/jpeg;base64,").hasSizeLessThan((int) PageFolder.MAX_BYTES);

        write("big.svg", new byte[(int) PageFolder.MAX_BYTES]);
        PageFolder.Merged left = merge("<img src='big.svg'><img src='gone.svg'>", "");
        assertThat(left.leftOut()).isEqualTo(1);
        assertThat(left.html()).isEqualTo("<img src='big.svg'><img src='gone.svg'>");
    }

    @Test
    void whatAScriptHoldsAsTextIsLeftAsWritten_andTheTagsAroundItAreStillPlaced() throws IOException {
        write("a.png", "P");
        write("a.css", "p{background:url(a.png)}");
        String script = "<script>\nel.innerHTML = \"<img src='a.png'><p style='background:url(a.png)'><link rel=stylesheet href='a.css'>\";\n</script>";

        String img = "<img src=\"" + data("image/png", "P") + "\">";
        assertThat(merge("<img src='a.png'>" + script + "<img src=a.png>", "").html()).isEqualTo(img + script + img);
    }

    @Test
    void aPageMostlyOfKoreanIsMeasuredAsTheFrameMeasuresIt() throws IOException {
        write("p.gif", new byte[7_500_000]);

        PageFolder.Merged page = merge("가".repeat(900_000) + "<img src=p.gif>", "");

        assertThat(page.html().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo((int) PageFolder.MAX_BYTES);
        assertThat(page.leftOut()).isEqualTo(1);
    }

    @Test
    void aPictureCalledManyTimesIsReadOnce() throws IOException {
        write("a.png", "P");
        write("big.svg", new byte[(int) PageFolder.MAX_BYTES]);
        AtomicInteger looked = new AtomicInteger();

        PageFolder.Merged page = PageFolder.merge("<img src=a.png><img src=a.png><img src=a.png>", "", path -> {
            looked.incrementAndGet();
            return dir.resolve(path);
        });
        assertThat(looked).hasValue(1);
        assertThat(page.html()).isEqualTo(("<img src=\"" + data("image/png", "P") + "\">").repeat(3));

        looked.set(0);
        PageFolder.merge("<img src=big.svg>".repeat(50), "", path -> {
            looked.incrementAndGet();
            return dir.resolve(path);
        });
        // 줄이는 단계마다 한 번.
        assertThat(looked).hasValueLessThanOrEqualTo(4);
    }

    @Test
    void anAttachedPageReachesTheWholeOfItsOwnZip_andNoFileBesideIt() throws IOException {
        SessionWorkspaceService workspace = SessionWorkspaceService.at(dir, 1 << 20, 7);
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(zip)) {
            for (List<String> part : List.of(List.of("쪽/첫.html", "<meta charset=euc-kr>한글<img src=../img/a.png><img src=../../mine.png>"),
                    List.of("img/a.png", "P"))) {
                out.putNextEntry(new ZipEntry(part.get(0)));
                out.write(part.get(1).getBytes(Charset.forName("MS949")));
            }
        }
        workspace.put("ada", "s1", "site.zip", zip.toByteArray());
        workspace.put("ada", "s1", "mine.png", "M".getBytes(StandardCharsets.UTF_8));
        String page = workspace.list("ada", "s1").stream().map(Workspace.Entry::name).filter(n -> n.endsWith(".html")).findFirst().orElseThrow();

        assertThat(CanvasPages.attached(workspace, "ada", "s1", page, "ko").orElseThrow().html()).contains("한글", data("image/png", "P"))
                .contains("src=../../mine.png");
        assertThat(CanvasPages.attached(workspace, "ada", "s1", "site/none.html", "ko")).isEmpty();
    }
}
