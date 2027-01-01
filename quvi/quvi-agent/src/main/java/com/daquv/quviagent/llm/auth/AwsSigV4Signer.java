package com.daquv.quviagent.llm.auth;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.daquv.quviagent.llm.common.CustomHeaders;

/**
 * AWS Signature Version 4 header 서명. 외부 SDK 없이 직접 구현했다 — 폐쇄망 반입 부담 때문이다. 정확성은 AWS 공개 test
 * vector 로 잠근다.
 *
 * <p>서명하는 header 는 {@code host}·{@code x-amz-date}·({@code x-amz-security-token}) 뿐이다. 나머지 header 는 서명 밖이라
 * 중간 proxy 가 {@code Content-Type} 등을 고쳐도 서명이 깨지지 않는다.
 */
public class AwsSigV4Signer implements RequestSigner {

    private static final String ALGORITHM = "AWS4-HMAC-SHA256";
    private static final DateTimeFormatter AMZ_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final HexFormat HEX = HexFormat.of();

    private final AwsSigV4Credential credential;
    private final Clock clock;

    public AwsSigV4Signer(AwsSigV4Credential credential, Clock clock) {
        this.credential = credential;
        this.clock = clock;
    }

    @Override
    public void sign(String method, URI uri, byte[] body, Map<String, String> headers) {
        String amzDate = AMZ_DATE.format(clock.instant());
        String date = amzDate.substring(0, 8);
        String region = isBlank(credential.region()) ? regionOf(uri) : credential.region();
        String service = isBlank(credential.service()) ? serviceOf(uri) : credential.service();
        String scope = date + "/" + region + "/" + service + "/aws4_request";

        // 서명 시각은 AWS 가 ±5분으로 검사한다 — 서버 시계가 어긋나면 403 이다.
        TreeMap<String, String> signed = new TreeMap<>();
        signed.put("host", hostOf(uri));
        signed.put("x-amz-date", amzDate);
        CustomHeaders.put(headers, "X-Amz-Date", amzDate);
        if (!isBlank(credential.sessionToken())) {
            signed.put("x-amz-security-token", credential.sessionToken());
            CustomHeaders.put(headers, "X-Amz-Security-Token", credential.sessionToken());
        }
        String signedHeaders = String.join(";", signed.keySet());

        String canonicalRequest = method + "\n"
                + canonicalUri(uri) + "\n"
                + canonicalQuery(uri) + "\n"
                + signed.entrySet().stream()
                        .map(e -> e.getKey() + ":" + e.getValue().trim().replaceAll(" +", " ") + "\n")
                        .collect(Collectors.joining()) + "\n"
                + signedHeaders + "\n"
                + HEX.formatHex(sha256(body));
        String stringToSign = ALGORITHM + "\n" + amzDate + "\n" + scope + "\n"
                + HEX.formatHex(sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8)));

        byte[] key = hmac(("AWS4" + credential.secretAccessKey()).getBytes(StandardCharsets.UTF_8), date);
        key = hmac(key, region);
        key = hmac(key, service);
        key = hmac(key, "aws4_request");
        String signature = HEX.formatHex(hmac(key, stringToSign));

        CustomHeaders.put(headers, "Authorization", ALGORITHM + " Credential=" + credential.accessKeyId() + "/" + scope
                + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature);
    }

    /**
     * {@code bedrock-runtime.us-east-1.amazonaws.com}·{@code bedrock-mantle.us-east-1.api.aws}·
     * {@code vpce-….bedrock-runtime.us-east-1.vpce.amazonaws.com} — {@code bedrock} 으로 시작하는 label 다음이 region 이다.
     */
    static String regionOf(URI uri) {
        String[] labels = uri.getHost().split("\\.");
        for (int i = 0; i + 1 < labels.length; i++) {
            if (labels[i].startsWith("bedrock")) {
                return labels[i + 1];
            }
        }
        throw new IllegalStateException("요청 주소(" + uri.getHost() + ")에서 AWS region 을 알 수 없습니다 — "
                + "공급자 자격의 aws_sigv4 항목에 region 을 적어 주세요");
    }

    // bedrock-mantle 은 서명 이름이 따로다(IAM action 도 bedrock-mantle:CreateInference) — 같은 이름으로 서명하면 403.
    static String serviceOf(URI uri) {
        for (String label : uri.getHost().split("\\.")) {
            if (label.startsWith("bedrock-mantle")) {
                return "bedrock-mantle";
            }
        }
        return "bedrock";
    }

    // java.net.http 가 싣는 Host 와 같아야 한다 — 기본 port 면 port 를 빼고, 아니면 붙인다.
    private static String hostOf(URI uri) {
        int port = uri.getPort();
        boolean defaultPort = port == -1
                || ("https".equalsIgnoreCase(uri.getScheme()) && port == 443)
                || ("http".equalsIgnoreCase(uri.getScheme()) && port == 80);
        return defaultPort ? uri.getHost() : uri.getHost() + ":" + port;
    }

    // S3 가 아닌 서비스는 이미 encode 된 path 를 한 번 더 encode 한다(AWS SDK 와 같다). '/' 는 그대로 둔다.
    private static String canonicalUri(URI uri) {
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) {
            return "/";
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : path.getBytes(StandardCharsets.UTF_8)) {
            if (b == '/') {
                sb.append('/');
            } else {
                appendEncoded(sb, b);
            }
        }
        return sb.toString();
    }

    private static String canonicalQuery(URI uri) {
        String query = uri.getRawQuery();
        if (query == null || query.isEmpty()) {
            return "";
        }
        List<String[]> params = new ArrayList<>();
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String name = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            params.add(new String[] {encode(percentDecode(name)), encode(percentDecode(value))});
        }
        params.sort((a, b) -> a[0].equals(b[0]) ? a[1].compareTo(b[1]) : a[0].compareTo(b[0]));
        return params.stream().map(p -> p[0] + "=" + p[1]).collect(Collectors.joining("&"));
    }

    private static String encode(String s) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            appendEncoded(sb, b);
        }
        return sb.toString();
    }

    private static void appendEncoded(StringBuilder sb, byte b) {
        char c = (char) (b & 0xff);
        if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                || c == '-' || c == '_' || c == '.' || c == '~') {
            sb.append(c);
        } else {
            sb.append('%').append(HEX.withUpperCase().toHexDigits(b));
        }
    }

    // URLDecoder 는 '+' 를 공백으로 읽는다 — query 의 '+' 는 그대로 '+' 여야 서명이 맞는다.
    private static String percentDecode(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            if (c == '%' && i + 2 < s.length()) {
                out.write(HexFormat.fromHexDigits(s, i + 1, i + 3));
                i += 3;
            } else {
                byte[] bytes = Character.toString(c).getBytes(StandardCharsets.UTF_8);
                out.write(bytes, 0, bytes.length);
                i += Character.charCount(c);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
