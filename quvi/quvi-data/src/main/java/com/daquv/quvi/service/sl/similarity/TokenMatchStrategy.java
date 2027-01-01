package com.daquv.quvi.service.sl.similarity;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;

/**
 * 토큰 매칭 유사도 전략
 *
 * 문자열을 스크립트 경계(영문↔한글, 숫자↔문자)와 공백/특수문자에서 분리하여
 * 입력 토큰이 후보에 포함되는 비율로 유사도를 계산합니다.
 *
 * 예: "kb카드" → ["kb", "카드"], "KB국민카드" → ["kb", "국민", "카드"]
 *     → "kb"와 "카드" 모두 후보 토큰에 포함 → 2/2 = 1.0
 */
public class TokenMatchStrategy implements SimilarityStrategy {

    // 연속된 한글, 영문, 숫자 블록을 각각 토큰으로 추출
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[가-힣]+|[a-zA-Z]+|[0-9]+");

    // 한글 알파벳 음역 → 영문자 변환. LinkedHashMap = 삽입 순 매칭이라 긴 키를 먼저 넣어야
    // 한다 — "에이"가 "에이치"보다 앞에 오면 h 가 영영 안 나온다.
    private static final Map<String, String> KOREAN_ALPHABET_MAP = new LinkedHashMap<>();

    static {
        KOREAN_ALPHABET_MAP.put("더블유", "w");
        KOREAN_ALPHABET_MAP.put("에이치", "h");
        KOREAN_ALPHABET_MAP.put("에프", "f");
        KOREAN_ALPHABET_MAP.put("에스", "s");
        KOREAN_ALPHABET_MAP.put("엑스", "x");
        KOREAN_ALPHABET_MAP.put("와이", "y");
        KOREAN_ALPHABET_MAP.put("에이", "a");
        KOREAN_ALPHABET_MAP.put("비", "b");
        KOREAN_ALPHABET_MAP.put("씨", "c");
        KOREAN_ALPHABET_MAP.put("디", "d");
        KOREAN_ALPHABET_MAP.put("이", "e");
        KOREAN_ALPHABET_MAP.put("지", "g");
        KOREAN_ALPHABET_MAP.put("아이", "i");
        KOREAN_ALPHABET_MAP.put("제이", "j");
        KOREAN_ALPHABET_MAP.put("케이", "k");
        KOREAN_ALPHABET_MAP.put("엘", "l");
        KOREAN_ALPHABET_MAP.put("엠", "m");
        KOREAN_ALPHABET_MAP.put("엔", "n");
        KOREAN_ALPHABET_MAP.put("오", "o");
        KOREAN_ALPHABET_MAP.put("피", "p");
        KOREAN_ALPHABET_MAP.put("큐", "q");
        KOREAN_ALPHABET_MAP.put("알", "r");
        KOREAN_ALPHABET_MAP.put("티", "t");
        KOREAN_ALPHABET_MAP.put("유", "u");
        KOREAN_ALPHABET_MAP.put("브이", "v");
        KOREAN_ALPHABET_MAP.put("제트", "z");
    }

    // 한국어 외래어 → 영어 원어 변환 (similarity/korean-loanword.csv)
    private static final Map<String, String> KOREAN_LOAN_WORD_MAP = loadCsvMap("similarity/korean-loanword.csv");

    // 영↔한 양방향 동의어 사전 (similarity/word-synonym.csv)
    private static final Map<String, String> WORD_SYNONYM_MAP = loadSynonymMap("similarity/word-synonym.csv");

    private static Map<String, String> loadCsvMap(String resourcePath) {
        Map<String, String> map = new LinkedHashMap<>();
        loadCsv(resourcePath, (first, second) -> map.put(first, second));
        return map;
    }

    // 양방향 사전 — 한 줄이 두 방향의 항목이 된다.
    private static Map<String, String> loadSynonymMap(String resourcePath) {
        Map<String, String> map = new LinkedHashMap<>();
        loadCsv(resourcePath, (eng, kor) -> {
            map.put(eng, kor);
            map.put(kor, eng);
        });
        return map;
    }

    /**
     * 첫 줄(헤더)을 건너뛰고 {@code 앞,뒤} 한 쌍씩 읽어 {@code onPair} 로 넘긴다. 이 파일들은 클래스 초기화에서 읽히므로 실패하면
     * 클래스 로딩 실패로만 보인다 — 경로를 메시지에 싣는다.
     */
    static void loadCsv(String resourcePath, BiConsumer<String, String> onPair) {
        InputStream is = TokenMatchStrategy.class.getClassLoader().getResourceAsStream(resourcePath);
        if (is == null) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "CSV 리소스를 찾을 수 없습니다: " + resourcePath);
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            reader.readLine(); // skip header
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] parts = line.split(",", 2);
                if (parts.length == 2) {
                    onPair.accept(parts[0].trim(), parts[1].trim());
                }
            }
        } catch (IOException e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR, "CSV 를 읽지 못했습니다: " + resourcePath, e);
        }
    }

    @Override
    public double calculate(String text1, String text2) {
        List<String> inputTokens = tokenize(text1);
        List<String> candidateTokens = tokenize(text2);
        return computeScore(inputTokens, candidateTokens, text2.toLowerCase(Locale.ROOT));
    }

    @Override
    public double calculateWithPrecomputed(PrecomputedText input, PrecomputedText candidate) {
        return computeScore(input.tokens(), candidate.tokens(), candidate.lower());
    }

    private double computeScore(List<String> inputTokens, List<String> candidateTokens, String candidateLower) {
        if (inputTokens.isEmpty()) {
            return 0.0;
        }

        int matched = 0;

        for (String inputToken : inputTokens) {
            if (candidateTokens.contains(inputToken)) {
                // 1차: 토큰 equals 매칭
                matched++;
            } else if (candidateLower.contains(inputToken)) {
                // 2차: candidate 원문에 substring 포함
                matched++;
            } else {
                // 3차: 동의어 매칭
                String synonym = WORD_SYNONYM_MAP.get(inputToken);
                if (synonym != null && (candidateTokens.contains(synonym) || candidateLower.contains(synonym))) {
                    matched++;
                }
            }
        }

        return (double) matched / inputTokens.size();
    }

    @Override
    public String name() {
        return "TokenMatch";
    }

    /** 전부 lowercase 로 정규화한다. null·blank 는 빈 목록. */
    public List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }

        // 외래어를 영어 원어로 변환 후, 한글 알파벳 음역을 영문자로 변환
        String normalized = normalizeKoreanLoanWords(text);
        normalized = normalizeKoreanAlphabet(normalized);

        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN_PATTERN.matcher(normalized);
        while (matcher.find()) {
            tokens.add(matcher.group().toLowerCase(Locale.ROOT));
        }
        return tokens;
    }

    /**
     * 한글 알파벳 음역을 영문자로 변환한다 (소문자).
     * 예: {@code "케이비카드" → "kb카드"}, {@code "에이비씨" → "abc"}.
     *
     * <p>⚠️ <b>음역 문맥을 판별하지 않는다</b> — 매핑된 음절이면 일반 한글 안에서도 바뀐다
     * ({@code "이자율" → "e자율"}, {@code "오늘" → "o늘"}, {@code "유효기간" → "u효기간"}).
     * 비교 양쪽이 같은 변환을 거치므로 동일 문자열끼리는 여전히 매칭되지만, 단일 음절 키
     * (이·비·오·유·지·티 …)를 늘리면 그만큼 엉뚱한 substring 매칭이 는다.
     */
    public String normalizeKoreanAlphabet(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }

        StringBuilder result = new StringBuilder();
        int i = 0;

        while (i < text.length()) {
            boolean matched = false;

            for (Map.Entry<String, String> entry : KOREAN_ALPHABET_MAP.entrySet()) {
                String korean = entry.getKey();
                if (text.startsWith(korean, i)) {
                    result.append(entry.getValue());
                    i += korean.length();
                    matched = true;
                    break;
                }
            }

            if (!matched) {
                result.append(text.charAt(i));
                i++;
            }
        }

        return result.toString();
    }

    /**
     * 한국어 외래어를 영어 원어로 변환합니다.
     * 예: "카카오뱅크" → "카카오bank", "인슈어런스" → "insurance"
     */
    public String normalizeKoreanLoanWords(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }

        String result = text;
        for (Map.Entry<String, String> entry : KOREAN_LOAN_WORD_MAP.entrySet()) {
            result = result.replace(entry.getKey(), entry.getValue());
        }
        return result;
    }
}
