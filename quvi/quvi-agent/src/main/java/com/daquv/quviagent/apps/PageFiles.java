package com.daquv.quviagent.apps;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.apps.AppToolCalls.Outcome;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.CanvasPages;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 콘솔이 보이는 페이지(저장한 앱과 Canvas 의 초안)를 PPT·HTML 파일로 바꾸는 길 — PDF 는 보고 있는 브라우저가 그려 여기를 지나지 않는다. 페이지가 아니라 콘솔이 부른다 — 그래서 앱의 manifest 를
 * 묻지 않고, 파일은 콘솔이 사람에게 물은 뒤에만 저장한다. 부를 수 있는 것은 받은 배치·문서만으로 파일을 짓는 도구뿐이라 데이터를 읽지 않는다.
 * 파일은 데이터 서버의 일반 도구가 그 사람의 권한으로 만든다.
 */
@Slf4j
@Component
class PageFiles {

    static final String PLAN = "PlanReportPptx";
    static final String PPTX = "ExportReportPptx";
    static final String HTML = "ExportReportHtml";
    static final String FORMATS = "ReadReportFileFormats";

    private final ObjectProvider<AppToolCalls> calls;
    private final AppStore store;
    private final Accounts accounts;

    PageFiles(ObjectProvider<AppToolCalls> calls, AppStore store, Accounts accounts) {
        this.calls = calls;
        this.store = store;
        this.accounts = accounts;
    }

    /** 이 사람이 지금 받을 수 있는 형식({@code pptx}·{@code pdf}·{@code html}), 화면에 서는 차례대로. */
    List<String> formats(String person) {
        AppToolCalls door = calls.getIfAvailable();
        if (door == null) {
            return List.of();
        }
        Outcome told = door.call(person, null, ReportConversions.DATA_SERVER, FORMATS, Map.of());
        if (told instanceof Outcome.Done done) {
            return formatsIn(done);
        }
        // 연결하지 않은 사람에게는 형식을 보이고, 고르면 연결하는 길을 알린다.
        if (told instanceof Outcome.ActionRequired) {
            return List.of("pptx", "pdf", "html");
        }
        // 데이터 서버가 없으면 닫을 곳도 없고, PDF 는 화면이 혼자 만든다.
        if (told instanceof Outcome.NotFound) {
            return List.of("pdf");
        }
        log.warn("the file formats of a page could not be read: {}", told);
        return List.of();
    }

    /** @param app 파일이 되는 앱의 id. Canvas 의 초안이면 null */
    Outcome call(String person, String app, String name, Map<String, Object> arguments) {
        AppToolCalls door = calls.getIfAvailable();
        if (door == null || !Set.of(PLAN, PPTX, HTML).contains(name)) {
            return new Outcome.NotFound("This deployment makes no page file with " + name + ".");
        }
        if (HTML.equals(name)) {
            return html(door, person, app, arguments);
        }
        return door.call(person, app, ReportConversions.DATA_SERVER, name, arguments);
    }

    // 앱의 문서는 화면이 보내지 않는다 — 저장된 번들에서 한 장으로 합친다. 보고서에서 옮긴 앱은 제 문서의 원본을 보내므로 그대로 간다.
    private Outcome html(AppToolCalls door, String person, String app, Map<String, Object> arguments) {
        Map<String, Object> args = new LinkedHashMap<>(arguments);
        Object answers = args.remove("answers");
        if (answers != null) {
            String page = args.get("html") instanceof String given ? given : app == null ? null : documentOf(person, app);
            if (page == null) {
                return new Outcome.Refused("The page could not be read, so no HTML file was made.");
            }
            args.put("html", PageReplay.into(page, JsonMappers.DEFAULT.valueToTree(answers)));
        }
        return door.call(person, app, ReportConversions.DATA_SERVER, HTML, args);
    }

    private String documentOf(String person, String app) {
        Account account = accounts.usable(person).orElse(null);
        return account == null ? null : store.liveApp(app).filter(view -> store.readableBy(view, account))
                .flatMap(view -> store.bundleFiles(view.bundleHash()))
                .filter(files -> files.containsKey("index.html"))
                .map(files -> CanvasPages.single(files.get("index.html"), files)).orElse(null);
    }

    // 데이터 서버의 화면 도구는 답을 {success, data} 로 싸고, 구조로 주지 않으면 글이 같은 JSON 이다.
    private static List<String> formatsIn(Outcome.Done done) {
        JsonNode body = done.structured();
        try {
            body = body == null ? JsonMappers.DEFAULT.readTree(done.text()) : body;
        } catch (JsonProcessingException e) {
            return List.of();
        }
        List<String> formats = new ArrayList<>();
        (body.path("data").has("formats") ? body.path("data") : body).path("formats").forEach(one -> formats.add(one.asText()));
        return formats;
    }
}
