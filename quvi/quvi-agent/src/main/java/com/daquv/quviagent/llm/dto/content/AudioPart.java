package com.daquv.quviagent.llm.dto.content;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.util.Base64;

/**
 * 오디오 파트 — 녹음 한 건의 원시 바이트. 직렬화 시 바이트 길이만 노출한다({@link ImagePart} 와 같은 이유).
 *
 * <p>계약: {@code mediaType} 은 컨테이너까지만({@code audio/webm}) — 모델은 codec 매개변수를 읽지 않는다.
 */
@Getter
@EqualsAndHashCode
@ToString(onlyExplicitlyIncluded = true)
public class AudioPart implements LlmContent {

    @ToString.Include
    private final String mediaType;

    private final byte[] data;

    public AudioPart(String mediaType, byte[] data) {
        if (mediaType == null || mediaType.isBlank()) {
            throw new IllegalArgumentException("mediaType must not be blank");
        }
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("data must not be empty");
        }
        this.mediaType = mediaType;
        this.data = data;
    }

    public String toBase64() {
        return Base64.getEncoder().encodeToString(data);
    }

    /** {@code audio/webm} → {@code webm} — OpenAI 꼴 wire(input_audio·Transcriptions 의 파일 이름)는 컨테이너 이름만 받는다. */
    public String format() {
        int slash = mediaType.indexOf('/');
        return slash < 0 ? mediaType : mediaType.substring(slash + 1);
    }

    @ToString.Include(name = "bytes")
    private int byteLength() {
        return data.length;
    }
}
