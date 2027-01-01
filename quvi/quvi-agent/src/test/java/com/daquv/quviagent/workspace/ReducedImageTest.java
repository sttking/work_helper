package com.daquv.quviagent.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Random;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Purpose: invariant — an image over what a provider takes goes to the model as a smaller copy that says so, upright and within the
 * limit, and the file itself is not touched; one within the limit goes byte for byte.
 *
 * Rule: SBX-I9
 */
class ReducedImageTest {

    private static final byte[] ONE_PIXEL_WEBP = Base64.getDecoder()
            .decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");

    @TempDir
    Path dir;

    // Noise does not compress, so the file is as large as a real photograph of many more pixels.
    private static BufferedImage noise(int width, int height, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        Random random = new Random(7);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, 0xFF000000 | random.nextInt(0x1000000));
            }
        }
        return image;
    }

    private static byte[] encoded(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private static BufferedImage read(ReducedImage image) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(image.data()));
    }

    @Test
    void anImageOverTheByteLimitIsShownSmallerAndTheFileStaysAsItWas() throws Exception {
        byte[] original = encoded(noise(1600, 1200, BufferedImage.TYPE_INT_RGB), "png");
        Path file = Files.write(dir.resolve("photo.png"), original);
        assertThat(original.length).as("the fixture is over the limit").isGreaterThan((int) ReducedImage.MAX_BYTES);

        ReducedImage shown = ReducedImage.of(file, "image/png");

        assertThat(ReducedImage.needed(file)).isTrue();
        assertThat(shown.data().length).isLessThanOrEqualTo((int) ReducedImage.MAX_BYTES);
        BufferedImage read = read(shown);
        assertThat(shown.note()).contains("1600x1200 to " + read.getWidth() + "x" + read.getHeight());
        assertThat(Files.readAllBytes(file)).isEqualTo(original);
    }

    @Test
    void aLongScreenshotOfFewBytesIsShownSmallerToo() throws Exception {
        Path file = Files.write(dir.resolve("long.png"),
                encoded(new BufferedImage(300, 9000, BufferedImage.TYPE_INT_RGB), "png"));

        BufferedImage read = read(ReducedImage.of(file, "image/png"));

        assertThat(read.getHeight()).isLessThanOrEqualTo(3000);
        assertThat(read.getWidth() * 30.0 / read.getHeight()).isBetween(0.95, 1.05);
    }

    @Test
    void anImageWithinTheLimitGoesByteForByte() throws Exception {
        byte[] small = encoded(noise(40, 30, BufferedImage.TYPE_INT_RGB), "png");

        ReducedImage shown = ReducedImage.of(Files.write(dir.resolve("s.png"), small), "image/png");

        assertThat(shown.data()).isEqualTo(small);
        assertThat(shown.note()).isNull();
    }

    // A phone stores the picture lying down and says so in EXIF; the copy carries no EXIF.
    @Test
    void aPhotographStoredLyingDownIsShownUpright() throws Exception {
        BufferedImage lying = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = lying.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 200, 200);
        g.setColor(Color.BLUE);
        g.fillRect(200, 0, 200, 200);
        g.dispose();
        byte[] jpeg = withOrientation(encoded(lying, "jpg"), 6);

        ReducedImage shown = ReducedImage.within(jpeg, "image/jpeg", 1_000_000, 1000);

        BufferedImage read = read(shown);
        assertThat(read.getWidth()).isEqualTo(200);
        assertThat(read.getHeight()).isEqualTo(400);
        assertThat(new Color(read.getRGB(100, 50)).getRed()).as("the left of the stored picture is its top").isGreaterThan(200);
        assertThat(new Color(read.getRGB(100, 350)).getBlue()).isGreaterThan(200);
        assertThat(shown.note()).contains("200x400");
    }

    @Test
    void aWebpIsReadAndABrokenImageSaysItCouldNotBeRead() throws Exception {
        assertThat(ReducedImage.within(ONE_PIXEL_WEBP, "image/webp", 1_000_000, 1000).data()).isNotEmpty();

        Path broken = Files.write(dir.resolve("broken.png"), new byte[(int) ReducedImage.MAX_BYTES + 1]);
        assertThatThrownBy(() -> ReducedImage.of(broken, "image/png")).isInstanceOf(IOException.class)
                .hasMessageContaining("cannot be read here");
    }

    private static byte[] withOrientation(byte[] jpeg, int orientation) {
        byte[] exif = {(byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1,
                0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
        byte[] out = Arrays.copyOf(jpeg, jpeg.length + exif.length);
        System.arraycopy(exif, 0, out, 2, exif.length);
        System.arraycopy(jpeg, 2, out, 2 + exif.length, jpeg.length - 2);
        return out;
    }
}
