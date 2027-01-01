package com.daquv.quviagent.workspace;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.FileImageInputStream;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * 모델에 보낼 그림 — provider 의 한도 안이면 파일 그대로, 넘으면 줄인 사본이다. 원본 파일은 건드리지 않는다.
 *
 * <p>함정: 한도를 넘는 그림은 그 그림만이 아니라 요청 전체를 실패시키고, 그림이 대화에 남아 있는 동안 턴의 모든 호출이 같은 까닭으로 실패한다.
 *
 * @param note 줄였으면 모델에게 알릴 말, 그대로면 null
 */
public record ReducedImage(String mediaType, byte[] data, String note) {

    /** 그대로 보내는 그림 한 장의 상한 — 가장 좁은 provider 한도(base64 로 5MB)에 맞춘 원래 바이트 수다. */
    public static final long MAX_BYTES = 3_750_000;
    private static final long SCREEN_BYTES = 12L * 1024 * 1024;
    // 한 변의 상한(Anthropic 8000px).
    private static final int MAX_SIDE = 8000;
    // 줄인 사본의 긴 변 — 앞의 것부터 써 보고 바이트가 넘치면 다음으로 간다.
    private static final int[] SIDES = {3000, 2000, 1400, 1000, 700};
    // 펼친 그림이 메모리에서 차지하는 픽셀의 상한(4바이트씩). 넘는 그림은 읽을 때부터 솎는다.
    private static final long DECODED_PIXELS = 24_000_000;
    // webp 는 솎아 읽어도 전체를 펼친다.
    private static final long WEBP_PIXELS = 50_000_000;
    private static final float JPEG_QUALITY = 0.85f;
    private static final int EXIF_HEAD_BYTES = 256 * 1024;
    // 여러 턴이 큰 그림을 함께 펼치면 메모리가 그만큼 곱해진다.
    private static final Object ONE_AT_A_TIME = new Object();

    private interface Source {
        ImageInputStream open() throws IOException;
    }

    private record Size(int width, int height) {
        int longSide() {
            return Math.max(width, height);
        }

        boolean fits() {
            return longSide() <= MAX_SIDE;
        }

        @Override
        public String toString() {
            return width + "x" + height;
        }
    }

    /** 모델에 보일 때 줄여야 하는가 — 파일의 머리만 읽는다. 읽지 못하면 크기로만 본다. */
    public static boolean needed(Path file) {
        try {
            if (Files.size(file) > MAX_BYTES) {
                return true;
            }
            return !size(() -> new FileImageInputStream(file.toFile())).fits();
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** @throws IOException 줄여야 하는데 그림을 읽지 못한다 — 글은 모델에게 보일 만하다 */
    public static ReducedImage of(Path file, String mediaType) throws IOException {
        if (!needed(file)) {
            return new ReducedImage(mediaType, Files.readAllBytes(file), null);
        }
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(EXIF_HEAD_BYTES);
        }
        return reduced(() -> new FileImageInputStream(file.toFile()), head, mediaType, MAX_BYTES, SIDES[0]);
    }

    /**
     * 사람의 화면에 그릴 줄인 사본.
     *
     * @throws IOException 그림을 읽지 못하거나 화소가 너무 많다
     */
    static ReducedImage forScreen(Path file, String mediaType) throws IOException {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(EXIF_HEAD_BYTES);
        }
        return reduced(() -> new FileImageInputStream(file.toFile()), head, mediaType, SCREEN_BYTES, SIDES[0]);
    }

    /** {@link #of(Path, String)} 와 같되 내용이 메모리에 있다. */
    public static ReducedImage of(byte[] image, String mediaType) throws IOException {
        Source source = () -> new MemoryCacheImageInputStream(new ByteArrayInputStream(image));
        if (image.length <= MAX_BYTES) {
            boolean fits;
            try {
                fits = size(source).fits();
            } catch (IOException | RuntimeException e) {
                fits = true;
            }
            if (fits) {
                return new ReducedImage(mediaType, image, null);
            }
        }
        return reduced(source, image, mediaType, MAX_BYTES, SIDES[0]);
    }

    /**
     * {@code maxBytes} 안으로 줄인 사본 — 한 요청에 여러 장이 실릴 때 저마다 덜 쓰게 한다.
     *
     * @throws IOException 그림을 읽지 못하거나 그만큼 줄지 않는다
     */
    static ReducedImage within(byte[] image, String mediaType, long maxBytes, int maxSide) throws IOException {
        return reduced(() -> new MemoryCacheImageInputStream(new ByteArrayInputStream(image)), image, mediaType, maxBytes,
                maxSide);
    }

    private static ReducedImage reduced(Source source, byte[] head, String mediaType, long maxBytes, int maxSide)
            throws IOException {
        try {
            synchronized (ONE_AT_A_TIME) {
                Size from = size(source);
                BufferedImage decoded = decode(source, from, maxSide);
                int orientation = "image/jpeg".equals(mediaType) ? orientation(head) : 1;
                boolean photo = "image/jpeg".equals(mediaType);
                for (int side : SIDES) {
                    if (side > maxSide) {
                        continue;
                    }
                    BufferedImage drawn = drawn(decoded, Math.min(side, from.longSide()), orientation);
                    byte[] png = photo ? new byte[0] : png(drawn);
                    boolean keepPng = !photo && png.length <= maxBytes;
                    byte[] out = keepPng ? png : jpeg(drawn);
                    if (out.length <= maxBytes) {
                        // 돌려세운 그림은 가로세로가 바뀐다 — 원본도 사람이 보는 방향으로 적는다.
                        Size was = orientation >= 5 ? new Size(from.height(), from.width()) : from;
                        return new ReducedImage(keepPng ? "image/png" : "image/jpeg", out, "a reduced copy, "
                                + was + " to " + new Size(drawn.getWidth(), drawn.getHeight())
                                + " pixels; the original file is kept as it was");
                    }
                }
            }
        } catch (RuntimeException e) {
            // ImageIO 의 읽는 쪽은 깨진 그림에 검사하지 않는 예외를 던진다.
            throw new IOException("the image could not be read", e);
        }
        throw new IOException("the image could not be made small enough");
    }

    private static ImageReader reader(ImageInputStream in) throws IOException {
        Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
        if (!readers.hasNext()) {
            throw new IOException("the image is of a kind that cannot be read here");
        }
        ImageReader reader = readers.next();
        reader.setInput(in, true, true);
        return reader;
    }

    private static Size size(Source source) throws IOException {
        try (ImageInputStream in = source.open()) {
            ImageReader reader = reader(in);
            try {
                return new Size(reader.getWidth(0), reader.getHeight(0));
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage decode(Source source, Size from, int target) throws IOException {
        long pixels = (long) from.width() * from.height();
        try (ImageInputStream in = source.open()) {
            ImageReader reader = reader(in);
            try {
                if (pixels > WEBP_PIXELS && "webp".equalsIgnoreCase(reader.getFormatName())) {
                    throw new IOException("the image holds too many pixels (" + from + ")");
                }
                ImageReadParam param = reader.getDefaultReadParam();
                // 줄일 크기의 두 배까지는 남겨 매끈하게 줄인다.
                int step = Math.max(from.longSide() / (target * 2), (int) Math.ceil(Math.sqrt((double) pixels / DECODED_PIXELS)));
                if (step > 1) {
                    param.setSourceSubsampling(step, step, 0, 0);
                }
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage drawn(BufferedImage image, int longSide, int orientation) {
        double scale = Math.min(1.0, (double) longSide / Math.max(image.getWidth(), image.getHeight()));
        int w = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(image.getHeight() * scale));
        boolean turned = orientation >= 5;
        BufferedImage out = new BufferedImage(turned ? h : w, turned ? w : h, image.getColorModel().hasAlpha()
                ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.transform(upright(orientation, w, h));
            g.drawImage(image, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    // EXIF Orientation 의 여덟 값 — 사진의 화소는 누운 채로 저장되고 이 값만 바로 세우라고 말한다. 다시 쓴 사본에는 그 값이 없다.
    private static AffineTransform upright(int orientation, int w, int h) {
        return switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> new AffineTransform();
        };
    }

    /** JPEG 의 앞머리에서 EXIF Orientation 을 읽는다. 없거나 읽지 못하면 1. */
    static int orientation(byte[] b) {
        int at = 2;
        while (at + 4 <= b.length && (b[at] & 0xFF) == 0xFF) {
            int marker = b[at + 1] & 0xFF;
            int length = (b[at + 2] & 0xFF) << 8 | b[at + 3] & 0xFF;
            int body = at + 4;
            if (marker == 0xDA || length < 2) {
                return 1;
            }
            if (marker == 0xE1 && body + 14 <= b.length && b[body] == 'E' && b[body + 1] == 'x' && b[body + 2] == 'i'
                    && b[body + 3] == 'f') {
                return orientationIn(b, body + 6, Math.min(b.length, at + 2 + length));
            }
            at += 2 + length;
        }
        return 1;
    }

    private static int orientationIn(byte[] b, int tiff, int end) {
        boolean little = b[tiff] == 'I';
        long ifd = tiff + number(b, tiff + 4, 4, little);
        if (ifd + 2 > end) {
            return 1;
        }
        long count = number(b, (int) ifd, 2, little);
        for (long i = 0; i < count; i++) {
            long entry = ifd + 2 + i * 12;
            if (entry + 12 > end) {
                return 1;
            }
            if (number(b, (int) entry, 2, little) == 0x0112) {
                long value = number(b, (int) entry + 8, 2, little);
                return value >= 1 && value <= 8 ? (int) value : 1;
            }
        }
        return 1;
    }

    private static long number(byte[] b, int at, int bytes, boolean little) {
        long out = 0;
        for (int i = 0; i < bytes; i++) {
            out = out << 8 | b[little ? at + bytes - 1 - i : at + i] & 0xFF;
        }
        return out;
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream to = new MemoryCacheImageOutputStream(out)) {
            ImageIO.write(image, "png", to);
        }
        return out.toByteArray();
    }

    private static byte[] jpeg(BufferedImage image) throws IOException {
        BufferedImage flat = image;
        if (image.getColorModel().hasAlpha()) {
            // JPEG 에는 투명이 없다 — 비워 두면 검게 나온다.
            flat = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = flat.createGraphics();
            g.drawImage(image, 0, 0, Color.WHITE, null);
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (MemoryCacheImageOutputStream to = new MemoryCacheImageOutputStream(out)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            writer.setOutput(to);
            writer.write(null, new IIOImage(flat, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
