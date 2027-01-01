package com.daquv.quviagent.llm.dto.content;

import java.util.Base64;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

/**
 * 이미지 파트. 원시 바이트를 보관하며, 필요 시 base64로 인코딩해 제공한다.
 * 직렬화 시 바이트 길이만 노출 (큰 payload를 로그에 남기지 않음).
 */
@Getter
@EqualsAndHashCode
@ToString(onlyExplicitlyIncluded = true)
public class ImagePart implements LlmContent {

    @ToString.Include
    private final String mediaType;

    private final byte[] data;

    public ImagePart(String mediaType, byte[] data) {
        if (mediaType == null || mediaType.isBlank()) {
            throw new IllegalArgumentException("mediaType must not be blank");
        }
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must not be empty");
        }
        this.mediaType = mediaType;
        this.data = data;
    }

    public static ImagePart ofBytes(String mediaType, byte[] data) {
        return new ImagePart(mediaType, data);
    }

    public static ImagePart ofBase64(String mediaType, String base64) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalArgumentException("base64 must not be blank");
        }
        return new ImagePart(mediaType, Base64.getDecoder().decode(base64));
    }

    public String toBase64() {
        return Base64.getEncoder().encodeToString(data);
    }

    @ToString.Include(name = "bytes")
    private int byteLength() {
        return data.length;
    }
}
