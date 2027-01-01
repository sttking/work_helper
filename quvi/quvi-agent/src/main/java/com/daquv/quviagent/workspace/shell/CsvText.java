package com.daquv.quviagent.workspace.shell;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 올라온 글 파일(CSV·TSV·TXT 등) 바이트 → 문자열. 한국 Windows Excel 의 "CSV(쉼표로 분리)"·"텍스트(탭으로 분리)" 저장은
 * BOM 없는 MS949 라 UTF-8 로만 읽으면 한글이 깨진다 — 확장자마다 따로 고르지 말고 글 파일은 모두 여기로 읽는다.
 *
 * <p>quvi·web_quvi 에 같은 구현의 사본이 있다 — 한쪽을 고치면 다른 쪽도 고칠 것.
 */
public final class CsvText {

    private static final Charset MS949 = Charset.forName("MS949");

    private CsvText() {}

    /**
     * BOM 이 있으면 그 인코딩, 없으면 UTF-8, UTF-8 로 읽히지 않으면 MS949. BOM 은 벗겨서 돌려준다 — 남기면
     * 선두 U+FEFF 가 첫 컬럼명에 붙어 그 컬럼을 이름으로 찾지 못한다.
     *
     * @throws IOException BOM 이 선언한 인코딩으로 읽히지 않을 때
     */
    public static String decode(byte[] bytes) throws IOException {
        Bom bom = sniffBom(bytes);
        Charset charset = bom == null ? StandardCharsets.UTF_8 : bom.charset();
        int offset = bom == null ? 0 : bom.length();
        try {
            // 관대한 디코더는 깨진 바이트를 U+FFFD 로 삼켜 MS949 판별 기회 없이 조용히 틀린다.
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset))
                    .toString();
        } catch (CharacterCodingException notDeclared) {
            // BOM 은 인코딩 선언이라 MS949 로 내려가면 UTF-16 파일이 예외 없이 mojibake 가 된다.
            if (bom != null) {
                throw new IOException("CSV 디코딩 실패 — BOM 이 선언한 " + charset.name()
                        + " 로 읽히지 않는다", notDeclared);
            }
            // EUC-KR 이 아니라 MS949 — EUC-KR 에는 확장 완성형(똠·햏·뷁 등)이 없다.
            return new String(bytes, MS949);
        }
    }

    /** {@link #decode} 가 실패하면 UTF-8 로 관대하게 읽는다 — 실패를 알릴 길 없이 본문을 넘겨야 하는 첨부 경로용. */
    public static String decodeOrUtf8(byte[] bytes) {
        try {
            return decode(bytes);
        } catch (IOException e) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    /**
     * 글 파일을 흘려 읽는 법 — {@link #decodeOrUtf8} 과 같은 글자를 내되 통째로 올리지 않는다.
     *
     * @param clean 그 인코딩으로 깨진 곳 없이 읽힌다
     */
    public record Read(Charset charset, int bomLength, boolean clean) {

        public boolean cleanUtf8WithBom() {
            return clean && bomLength == 3;
        }

        /** BOM 뒤부터. 깨진 바이트는 U+FFFD 다. */
        public Reader open(Path file) throws IOException {
            InputStream in = Files.newInputStream(file);
            in.skipNBytes(bomLength);
            return new BufferedReader(new InputStreamReader(in, charset));
        }
    }

    /** 파일을 한 번 훑어 {@link #decode} 와 같은 차례로 인코딩을 정한다. */
    public static Read sniff(Path file) throws IOException {
        Bom bom;
        try (InputStream in = Files.newInputStream(file)) {
            bom = sniffBom(in.readNBytes(3));
        }
        Charset charset = bom == null ? StandardCharsets.UTF_8 : bom.charset();
        int skip = bom == null ? 0 : bom.length();
        try (InputStream in = Files.newInputStream(file)) {
            in.skipNBytes(skip);
            Reader strict = new InputStreamReader(in, charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
            strict.transferTo(Writer.nullWriter());
            return new Read(charset, skip, true);
        } catch (CharacterCodingException e) {
            return bom == null ? new Read(MS949, 0, true) : new Read(StandardCharsets.UTF_8, skip == 3 ? 3 : 0, false);
        }
    }

    private record Bom(Charset charset, int length) {}

    private static Bom sniffBom(byte[] b) {
        if (b.length >= 3 && b[0] == (byte) 0xEF && b[1] == (byte) 0xBB && b[2] == (byte) 0xBF) {
            return new Bom(StandardCharsets.UTF_8, 3);
        }
        if (b.length >= 2 && b[0] == (byte) 0xFE && b[1] == (byte) 0xFF) {
            return new Bom(StandardCharsets.UTF_16BE, 2);
        }
        if (b.length >= 2 && b[0] == (byte) 0xFF && b[1] == (byte) 0xFE) {
            return new Bom(StandardCharsets.UTF_16LE, 2);
        }
        return null;
    }
}
