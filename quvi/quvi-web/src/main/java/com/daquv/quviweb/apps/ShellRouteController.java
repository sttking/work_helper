package com.daquv.quviweb.apps;

import java.nio.charset.StandardCharsets;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.util.UriUtils;

import jakarta.servlet.http.HttpServletRequest;

/** The shell is one page; a screen path is answered with it and the page reads the path. */
@Controller
public class ShellRouteController {

    @GetMapping("/app/{appId}")
    public String appScreen() {
        return "forward:/index.html";
    }

    /** The root opens the default chat while the person keeps one, so the new conversation has an address of its own. */
    @GetMapping({"/new", "/session/{sessionId}"})
    public String sessionScreen() {
        return "forward:/index.html";
    }

    /** The rooms people talk in: the list, a new room, and one room. */
    @GetMapping({"/messages", "/messages/{roomId}"})
    public String messagesScreen() {
        return "forward:/index.html";
    }

    // Links already sent out (notifications, bookmarks) still carry the old paths; the query rides along.
    @GetMapping("/c")
    public String movedNewConversation(HttpServletRequest request) {
        return moved("/", request);
    }

    @GetMapping("/c/{sessionId}")
    public String movedSession(@PathVariable String sessionId, HttpServletRequest request) {
        return moved("/session/" + segment(sessionId), request);
    }

    // web_quvi's conversation address, held by notifications and bookmarks.
    @GetMapping("/chat")
    public String movedChat(HttpServletRequest request) {
        return moved("/", request);
    }

    @GetMapping("/chat/{sessionId}")
    public String movedChatSession(@PathVariable String sessionId, HttpServletRequest request) {
        return moved("/session/" + segment(sessionId), request);
    }

    @GetMapping("/a/{appId}")
    public String movedApp(@PathVariable String appId, HttpServletRequest request) {
        return moved("/app/" + segment(appId), request);
    }

    /** web_quvi's operator screens and the reporter's VOC list, held by notification mails and bookmarks: the screen moves to the Admin app or opens a conversation. */
    @GetMapping({"/admin", "/admin/**", "/semantic-layer", "/voc"})
    public String oldScreenLinkScreen() {
        return "forward:/index.html";
    }

    /** A report's old address, held by shared links and bookmarks: the screen says reports are apps now. */
    @GetMapping({"/report", "/report/{reportId}"})
    public String movedReportScreen() {
        return "forward:/index.html";
    }

    // The steps of signing in were pages of their own under web_quvi; here they are stages of the sign-in screen.
    @GetMapping({"/password-change", "/second-factor", "/second-factor/**", "/setup", "/setup/**"})
    public String signInStepMoved(HttpServletRequest request) {
        return moved("/login", request);
    }

    /** A Notification's response link, already sent out: the screen opens a conversation that reads it. */
    @GetMapping("/notification-response")
    public String notificationResponseScreen() {
        return "forward:/index.html";
    }

    /** Where a result file link that could not be opened lands, with the reason in the query. */
    @GetMapping("/link-unavailable")
    public String linkUnavailableScreen() {
        return "forward:/index.html";
    }

    /** People and roles are quring's own: a screen of the shell, not an app. */
    @GetMapping("/users")
    public String peopleScreen() {
        return "forward:/index.html";
    }

    /** The list screen of the person's apps. */
    @GetMapping({"/apps", "/apps/market"})
    public String appListScreen() {
        return "forward:/index.html";
    }

    @GetMapping("/settings")
    public String settingsScreen() {
        return "forward:/index.html";
    }

    /** The desktop app's installers — the address the installed app opens when it cannot update itself. */
    @GetMapping("/native")
    public String desktopScreen() {
        return "forward:/index.html";
    }

    /** Where the desktop app sends the system browser to hand its sign-in over: a page of its own, outside the shell. */
    @GetMapping("/native/login")
    public String desktopLoginScreen() {
        return "forward:/index.html";
    }

    /** 서버 — the desktop app's tray and approval window open it by this name. */
    @GetMapping("/servers")
    public String serversScreen() {
        return "forward:/index.html";
    }

    @GetMapping("/audit-log")
    public String auditLogScreen() {
        return "forward:/index.html";
    }

    @GetMapping("/custom-context")
    public String customContextScreen() {
        return "forward:/index.html";
    }

    /** The queue of open Questions, and one Issue: the addresses an Issue's notification names. */
    @GetMapping("/admin/inbox/answer")
    public String inboxAnswerScreen() {
        return "forward:/index.html";
    }

    @GetMapping("/admin/inbox/{id:\\d+}")
    public String inboxIssueScreen() {
        return "forward:/index.html";
    }

    // Mail and Issue text already sent carry the old word; the query rides along.
    @GetMapping("/admin/issues/answer")
    public String movedInboxAnswer(HttpServletRequest request) {
        return moved("/admin/inbox/answer", request);
    }

    @GetMapping("/admin/issues/{id:\\d+}")
    public String movedInboxIssue(@PathVariable String id, HttpServletRequest request) {
        return moved("/admin/inbox/" + segment(id), request);
    }

    /** The page an MCP client's link opens: the card the agent raised for a secret, a screen of the shell (the card token rides in the query). */
    @GetMapping("/quvi-bot/secret-card")
    public String secretCardScreen() {
        return "forward:/index.html";
    }

    private static String moved(String to, HttpServletRequest request) {
        String query = request.getQueryString();
        return "redirect:" + (query == null ? to : to + "?" + query);
    }

    private static String segment(String decoded) {
        return UriUtils.encodePathSegment(decoded, StandardCharsets.UTF_8);
    }

    /** Sign-in and signup, and the consent an outside client sends a person to — all screens of this page. */
    @GetMapping({"/login", "/signup", "/oauth/authorize"})
    public String signInScreen() {
        return "forward:/index.html";
    }
}
