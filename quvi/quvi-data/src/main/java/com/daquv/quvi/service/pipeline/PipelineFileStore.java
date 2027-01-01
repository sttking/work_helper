package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.UUID;

/**
 * 사람이 Pipeline 에 올린 파일의 text_store 자리 — 압축을 풀고 UTF-8 글로 읽은 본문과 그 사실(이름·크기·sha256). 첫 줄이 사실의
 * JSON 이고 그 뒤가 본문이다. 한 번 쓰면 바꾸지 않는다: 정의가 id 로 가리키고, 다른 파일을 올리면 새 id 다. 본문은 원천의 모든 값을
 * 담아 원본과 같이 at-rest 키로 봉한다.
 */
@Component
@RequiredArgsConstructor
public class PipelineFileStore {

    // 봉하는 단위 — 파일 하나를 통째로 봉하면 그 크기의 평문과 암호문이 함께 힙에 선다.
    static final int CHUNK_CHARS = 1_000_000;

    private final TextStoreService textStore;
    private final StoredValueCipher cipher;
    private final ObjectMapper json;

    /** 올린 파일의 사실 — {@code bytes} 는 UTF-8 로 읽은 본문의 크기, {@code sha256} 은 그 본문의 것이다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Meta(String fileId, String name, long bytes, String sha256, String uploadedBy, String uploadedAt) {
    }

    static String entity(Long pipelineId, String fileId) {
        return pipelineId + ":" + fileId;
    }

    static String chunkField(int n) {
        return String.format("b%05d", n);
    }

    public Meta write(Long pipelineId, String name, String text, String uploadedBy) {
        String fileId = UUID.randomUUID().toString().replace("-", "");
        String entity = entity(pipelineId, fileId);
        Meta meta = new Meta(fileId, name, text.getBytes(StandardCharsets.UTF_8).length, sha256(text), uploadedBy,
                LocalDateTime.now().toString());
        String all;
        try {
            // 사실의 JSON 은 한 줄이다 — 줄바꿈은 JSON 이 \n 으로 적는다.
            all = json.writeValueAsString(meta) + "\n" + text;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("올린 파일의 사실을 적을 수 없습니다", e);
        }
        int chunks = 0;
        for (int at = 0; at < all.length(); ) {
            int end = Math.min(all.length(), at + CHUNK_CHARS);
            // 짝을 이룬 글자(surrogate)를 가르지 않는다.
            if (end < all.length() && Character.isHighSurrogate(all.charAt(end - 1))) end--;
            textStore.write(TextStoreEntityType.PIPELINE_FILE, entity, chunkField(++chunks),
                    cipher.seal(all.substring(at, end)));
            at = end;
        }
        return meta;
    }

    /** @return 올린 파일의 사실. 없으면 null */
    public Meta meta(Long pipelineId, String fileId) {
        String first = chunk(pipelineId, fileId, 1);
        if (first == null) return null;
        int eol = first.indexOf('\n');
        if (eol < 0) return null;
        try {
            return json.readValue(first.substring(0, eol), Meta.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** @return 본문. 파일이 없거나 열 수 없으면(at-rest 키가 바뀌었다) null */
    public String read(Long pipelineId, String fileId) {
        StringBuilder out = new StringBuilder();
        for (int n = 1; ; n++) {
            String chunk = chunk(pipelineId, fileId, n);
            if (chunk == null) break;
            out.append(chunk);
        }
        int eol = out.indexOf("\n");
        return eol < 0 ? null : out.substring(eol + 1);
    }

    private String chunk(Long pipelineId, String fileId, int n) {
        if (pipelineId == null || fileId == null || fileId.isBlank()) return null;
        return cipher.open(textStore.read(TextStoreEntityType.PIPELINE_FILE, entity(pipelineId, fileId), chunkField(n)));
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                    text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
