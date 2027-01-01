package com.daquv.quvi.fixture;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Salesforce REST API 의 흉내 — client credentials token, SOQL query(여러 page), 객체 describe. 응답 모양은 공개 REST API
 * 문서의 것이다. 질의 응답은 SOQL 원문을 키로 미리 심는다.
 */
public final class SalesforceStub implements AutoCloseable {

    public static final String CLIENT_ID = "client-id-1";
    public static final String CLIENT_SECRET = "client-secret-1";
    public static final String QUERY_PATH = "/services/data/v62.0/query";

    private final HttpServer server;
    private final Map<String, List<String>> pagesBySoql = new LinkedHashMap<>();
    private final Map<String, String> pages = new LinkedHashMap<>();
    private final Map<String, String> describes = new LinkedHashMap<>();
    private final List<String> objectNames = new ArrayList<>();
    private final Map<String, String> failures = new LinkedHashMap<>();
    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger tokensIssued = new AtomicInteger();
    private volatile String liveToken;
    private final Map<String, List<String>> bulkPagesBySoql = new LinkedHashMap<>();
    private final Map<String, String> bulkSoqlByJob = new LinkedHashMap<>();
    private final Map<String, Integer> bulkPolls = new LinkedHashMap<>();
    private final List<String> abortedJobs = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean holdBulkJobs;
    private volatile String jwtUser;
    private volatile PublicKey jwtKey;
    private volatile String lastClaims;

    public SalesforceStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/services/oauth2/token", this::token);
        server.createContext("/services/data/", this::data);
        server.start();
    }

    public String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public DbSource dbSource(long id) {
        return DbSource.builder().id(id).dbType(DbType.SALESFORCE).connectionType(ConnectionType.JDBC)
                .host(base()).dbUserId(CLIENT_ID).dbUserPw(CLIENT_SECRET).status(DbSource.STATUS_ACTIVE).build();
    }

    /** {@code soql} 의 결과를 page 들로 돌려준다 — 마지막 page 를 뺀 page 는 다음 page 주소를 싣는다. */
    public SalesforceStub query(String soql, long totalSize, String... recordPages) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < recordPages.length; i++) {
            String id = "01gQ" + pagesBySoql.size() + "-" + i;
            boolean last = i == recordPages.length - 1;
            String next = last ? "" : ",\"nextRecordsUrl\":\"" + QUERY_PATH + "/01gQ" + pagesBySoql.size() + "-" + (i + 1) + "\"";
            pages.put(id, "{\"totalSize\":" + totalSize + ",\"done\":" + last + next + ",\"records\":[" + recordPages[i] + "]}");
            ids.add(id);
        }
        pagesBySoql.put(soql, ids);
        return this;
    }

    /** {@code soql} 을 받으면 {@code status} 로 {@code body} 를 돌려준다. */
    public SalesforceStub fails(String soql, int status, String body) {
        failures.put(soql, status + "\n" + body);
        return this;
    }

    /** {@code fields} 는 describe 의 field JSON 들이다({@link #field}). */
    public SalesforceStub describe(String object, String... fields) {
        objectNames.add(object);
        describes.put(object.toLowerCase(), "{\"name\":\"" + object + "\",\"label\":\"" + object + "\",\"fields\":["
                + String.join(",", fields) + "]}");
        return this;
    }

    public static String field(String name, String type) {
        return field(name, type, 0, 0, null, null);
    }

    public static String field(String name, String type, int precision, int scale, String relationshipName,
                               String referenceTo) {
        return field(name, type, precision, scale, relationshipName, referenceTo, false);
    }

    /** 부모가 지워지면 함께 지워지는 master-detail field. */
    public static String masterDetail(String name, String relationshipName, String referenceTo) {
        return field(name, "reference", 0, 0, relationshipName, referenceTo, true);
    }

    private static String field(String name, String type, int precision, int scale, String relationshipName,
                                String referenceTo, boolean cascadeDelete) {
        return "{\"name\":\"" + name + "\",\"label\":\"" + name + "\",\"type\":\"" + type + "\",\"custom\":"
                + name.endsWith("__c") + ",\"nillable\":true,\"precision\":" + precision + ",\"scale\":" + scale
                + ",\"length\":0,\"relationshipName\":" + (relationshipName == null ? "null" : "\"" + relationshipName + "\"")
                + ",\"cascadeDelete\":" + cascadeDelete
                + ",\"referenceTo\":[" + (referenceTo == null ? "" : "\"" + referenceTo + "\"") + "]}";
    }

    /** {@code soql} 의 Bulk query 결과를 CSV page 들로 돌려준다 — page 마다 머리줄이 있다. */
    public SalesforceStub bulk(String soql, String... csvPages) {
        bulkPagesBySoql.put(soql, List.of(csvPages));
        return this;
    }

    /** Bulk job 을 abort 될 때까지 끝내지 않는다. */
    public SalesforceStub holdBulkJobs() {
        holdBulkJobs = true;
        return this;
    }

    public List<String> abortedJobs() {
        return List.copyOf(abortedJobs);
    }

    /** JWT bearer 를 받는다 — 그 사용자의 assertion 이 이 키로 서명됐을 때만 token 을 준다. */
    public SalesforceStub acceptJwt(String username, PublicKey key) {
        this.jwtUser = username;
        this.jwtKey = key;
        return this;
    }

    /** 마지막으로 받은 JWT 의 claims(JSON). */
    public String lastClaims() {
        return lastClaims;
    }

    /** 지금 쓰이는 token 을 만료시킨다 — 다음 API 호출은 401 을 받는다. */
    public void expireToken() {
        liveToken = "expired";
    }

    public int tokensIssued() {
        return tokensIssued.get();
    }

    /** 받은 API 호출(token 제외) — {@code GET path}. */
    public List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void token(HttpExchange exchange) throws IOException {
        Map<String, String> form = form(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        if ("urn:ietf:params:oauth:grant-type:jwt-bearer".equals(form.get("grant_type"))) {
            if (!validJwt(form.get("assertion"))) {
                send(exchange, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"invalid assertion\"}");
                return;
            }
            liveToken = "token-" + tokensIssued.incrementAndGet();
            send(exchange, 200, "{\"access_token\":\"" + liveToken + "\",\"instance_url\":\"" + base() + "\"}");
            return;
        }
        if (!"client_credentials".equals(form.get("grant_type")) || !CLIENT_ID.equals(form.get("client_id"))
                || !CLIENT_SECRET.equals(form.get("client_secret"))) {
            send(exchange, 400, "{\"error\":\"invalid_client\",\"error_description\":\"invalid client credentials\"}");
            return;
        }
        liveToken = "token-" + tokensIssued.incrementAndGet();
        send(exchange, 200, "{\"access_token\":\"" + liveToken + "\",\"instance_url\":\"" + base()
                + "\",\"token_type\":\"Bearer\"}");
    }

    private void data(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getRawPath();
        String query = exchange.getRequestURI().getRawQuery();
        calls.add(exchange.getRequestMethod() + " " + path);
        if (!("Bearer " + liveToken).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            send(exchange, 401, "[{\"message\":\"Session expired or invalid\",\"errorCode\":\"INVALID_SESSION_ID\"}]");
            return;
        }
        if (path.startsWith(JOBS_PATH)) {
            bulk(exchange, path.substring(JOBS_PATH.length()), query);
            return;
        }
        if (path.equals(QUERY_PATH) && query != null && query.startsWith("q=")) {
            String soql = URLDecoder.decode(query.substring(2), StandardCharsets.UTF_8);
            String failure = failures.get(soql);
            if (failure != null) {
                int split = failure.indexOf('\n');
                send(exchange, Integer.parseInt(failure.substring(0, split)), failure.substring(split + 1));
                return;
            }
            List<String> ids = pagesBySoql.get(soql);
            if (ids == null) {
                send(exchange, 400, "[{\"message\":\"unexpected query: " + soql.replace("\"", "'")
                        + "\",\"errorCode\":\"MALFORMED_QUERY\"}]");
                return;
            }
            send(exchange, 200, pages.get(ids.get(0)));
            return;
        }
        if (path.startsWith(QUERY_PATH + "/")) {
            String page = pages.get(path.substring(QUERY_PATH.length() + 1));
            send(exchange, page == null ? 404 : 200, page == null ? "[]" : page);
            return;
        }
        if (path.endsWith("/describe")) {
            String object = path.substring(path.lastIndexOf("/sobjects/") + "/sobjects/".length(), path.lastIndexOf('/'));
            String body = describes.get(object.toLowerCase());
            send(exchange, body == null ? 404 : 200, body == null
                    ? "[{\"message\":\"The requested resource does not exist\",\"errorCode\":\"NOT_FOUND\"}]" : body);
            return;
        }
        if (path.endsWith("/sobjects")) {
            StringBuilder body = new StringBuilder("{\"sobjects\":[");
            objectNames.forEach(name -> body.append("{\"name\":\"").append(name)
                    .append("\",\"label\":\"").append(name).append("\",\"queryable\":true,\"custom\":false},"));
            body.append("{\"name\":\"ApexLog\",\"label\":\"ApexLog\",\"queryable\":false,\"custom\":false}]}");
            send(exchange, 200, body.toString());
            return;
        }
        send(exchange, 404, "[]");
    }

    private static final String JOBS_PATH = "/services/data/v62.0/jobs/query";

    private synchronized void bulk(HttpExchange exchange, String rest, String query) throws IOException {
        String method = exchange.getRequestMethod();
        if ("POST".equals(method) && rest.isEmpty()) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String soql = new ObjectMapper().readTree(body).path("query").asText();
            if (!bulkPagesBySoql.containsKey(soql)) {
                send(exchange, 400, "[{\"message\":\"unexpected bulk query\",\"errorCode\":\"INVALIDJOB\"}]");
                return;
            }
            String id = String.format("750Q%011d", bulkSoqlByJob.size() + 1);
            bulkSoqlByJob.put(id, soql);
            bulkPolls.put(id, 0);
            send(exchange, 200, "{\"id\":\"" + id + "\",\"state\":\"UploadComplete\"}");
            return;
        }
        String id = rest.substring(1).split("/")[0];
        if (!bulkSoqlByJob.containsKey(id)) {
            send(exchange, 404, "[]");
            return;
        }
        if ("PATCH".equals(method)) {
            exchange.getRequestBody().readAllBytes();
            abortedJobs.add(id);
            send(exchange, 200, "{\"id\":\"" + id + "\",\"state\":\"Aborted\"}");
            return;
        }
        if (rest.endsWith("/results")) {
            List<String> pages = bulkPagesBySoql.get(bulkSoqlByJob.get(id));
            int at = 0;
            if (query != null && query.contains("locator=")) {
                at = Integer.parseInt(query.replaceAll(".*locator=([0-9]+).*", "$1"));
            }
            byte[] bytes = pages.get(at).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Sforce-Locator", at + 1 < pages.size() ? String.valueOf(at + 1) : "null");
            exchange.getResponseHeaders().add("Content-Type", "text/csv");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
            return;
        }
        int polls = bulkPolls.merge(id, 1, Integer::sum);
        String state = abortedJobs.contains(id) ? "Aborted" : polls > 1 && !holdBulkJobs ? "JobComplete" : "InProgress";
        send(exchange, 200, "{\"id\":\"" + id + "\",\"state\":\"" + state + "\"}");
    }

    private boolean validJwt(String assertion) {
        if (assertion == null || jwtKey == null) {
            return false;
        }
        String[] parts = assertion.split("\\.");
        if (parts.length != 3) {
            return false;
        }
        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(jwtKey);
            verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!verifier.verify(Base64.getUrlDecoder().decode(parts[2]))) {
                return false;
            }
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
        lastClaims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        return lastClaims.contains("\"iss\":\"" + CLIENT_ID + "\"") && lastClaims.contains("\"sub\":\"" + jwtUser + "\"");
    }

    private static Map<String, String> form(String body) {
        Map<String, String> form = new LinkedHashMap<>();
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                form.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return form;
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
