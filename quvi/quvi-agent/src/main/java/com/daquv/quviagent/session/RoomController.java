package com.daquv.quviagent.session;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.RoomsApi;
import com.daquv.quviagent.contract.SessionApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.session.SessionService.Rejected;
import com.daquv.quviagent.workspace.CanvasPages;
import com.daquv.quviagent.workspace.FilePreviews;
import com.daquv.quviagent.workspace.NoRoomException;
import com.daquv.quviagent.workspace.PreviewException;
import com.daquv.quviagent.workspace.WorkspaceMediaTypes;
import com.daquv.quviagent.workspace.shell.CsvText;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * 계약 {@code web-agent} 의 방 면 — {@code /api/rooms}. 부르는 사람은 검증한 신원 토큰의 한 사람이고, 참가하지 않은 방은 없는 방과 같은
 * 답이다.
 */
@Slf4j
@RestController
class RoomController {

    private static final String PATH = SessionController.PATH + "/rooms";
    private static final int DEFAULT_PAGE = 30;
    private static final int MAX_PAGE = 100;

    private final IdentityVerifier identity;
    private final RoomService rooms;
    private final CanvasFrames frames;
    private final FilePreviews previews;

    RoomController(IdentityVerifier identity, RoomService rooms, CanvasFrames frames, FilePreviews previews) {
        this.identity = identity;
        this.rooms = rooms;
        this.frames = frames;
        this.previews = previews;
    }

    @GetMapping(PATH)
    ResponseEntity<?> list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestParam(value = "cursor", required = false) String cursor,
                           @RequestParam(value = "limit", required = false) Integer limit) {
        return asPerson(auth, p -> ok(rooms.list(p.ownerId(), cursor, page(limit))));
    }

    @GetMapping(PATH + "/find")
    ResponseEntity<?> find(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestParam(value = "q", required = false) String q) {
        return asPerson(auth, p -> ok(rooms.search(p.ownerId(), q)));
    }

    @GetMapping(PATH + "/people")
    ResponseEntity<?> people(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestParam(value = "q", required = false) String q) {
        return asPerson(auth, p -> ok(rooms.people(p.ownerId(), q)));
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> open(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestBody RoomsApi.RoomOpenRequest body) {
        return asPerson(auth, p -> ok(rooms.open(p.ownerId(), p.displayName(), body)));
    }

    @GetMapping(PATH + "/{id}")
    ResponseEntity<?> get(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                          @PathVariable("id") String id) {
        return asPerson(auth, p -> ok(rooms.detail(id, p.ownerId())));
    }

    @GetMapping(PATH + "/{id}/messages")
    ResponseEntity<?> messages(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id,
                               @RequestParam(value = "before", required = false) Integer before,
                               @RequestParam(value = "limit", required = false) Integer limit) {
        return asPerson(auth, p -> ok(rooms.messages(id, p.ownerId(), before, page(limit))));
    }

    @PostMapping(path = PATH + "/{id}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> say(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                          @PathVariable("id") String id, @RequestBody RoomsApi.SayRequest body) {
        return asPerson(auth, p -> ok(rooms.say(id, p.ownerId(), body)));
    }

    @PostMapping(path = PATH + "/{id}/messages/{messageId}/edit", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> edit(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id, @PathVariable("messageId") String messageId,
                           @RequestBody RoomsApi.EditRequest body) {
        return asPerson(auth, p -> {
            rooms.edit(id, p.ownerId(), messageId, body.text());
            return done();
        });
    }

    @PostMapping(path = PATH + "/{id}/messages/{messageId}/recall", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> recall(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @PathVariable("messageId") String messageId,
                             @RequestBody(required = false) JsonNode body) {
        return asPerson(auth, p -> {
            rooms.recall(id, p.ownerId(), messageId);
            return done();
        });
    }

    @PostMapping(path = PATH + "/{id}/messages/{messageId}/reactions", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> react(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @PathVariable("messageId") String messageId,
                            @RequestBody RoomsApi.ReactRequest body) {
        return asPerson(auth, p -> ok(rooms.react(id, p.ownerId(), messageId,
                body == null ? null : body.emoji(), body == null ? null : body.add())));
    }

    @PostMapping(path = PATH + "/{id}/read", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> read(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id, @RequestBody(required = false) RoomsApi.ReadRequest body) {
        return asPerson(auth, p -> {
            rooms.read(id, p.ownerId(), body == null ? null : body.messageId());
            return done();
        });
    }

    @PostMapping(path = PATH + "/{id}/people", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> invite(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody RoomsApi.PeopleRequest body) {
        return asPerson(auth, p -> ok(rooms.invite(id, p.ownerId(), body.people())));
    }

    @PostMapping(path = PATH + "/{id}/leave", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> leave(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @RequestBody(required = false) JsonNode body) {
        return asPerson(auth, p -> ok(rooms.leave(id, p.ownerId())));
    }

    @PostMapping(path = PATH + "/{id}/title", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> title(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @RequestBody RoomsApi.TitleRequest body) {
        return asPerson(auth, p -> ok(rooms.rename(id, p.ownerId(), body.title())));
    }

    @PostMapping(path = PATH + "/{id}/agent-access", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> agentAccess(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id, @RequestBody RoomsApi.AgentAccessRequest body) {
        return asPerson(auth, p -> ok(rooms.agentAccess(id, p.ownerId(), body.agentsRead())));
    }

    // ===== 파일 =====

    @PostMapping(path = PATH + "/{id}/files", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<?> upload(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestParam("name") String name,
                             HttpServletRequest request) throws IOException {
        InputStream body = request.getInputStream();
        try {
            return asPerson(auth, p -> ok(rooms.upload(id, p.ownerId(), name, body, request.getContentLengthLong())));
        } finally {
            SessionController.drain(body);
        }
    }

    @PostMapping(path = PATH + "/{id}/files/from-session", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> fromSession(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id, @RequestBody RoomsApi.SessionFileRequest body) {
        return asPerson(auth, p -> ok(rooms.fromSession(id, p.ownerId(), body)));
    }

    @GetMapping(PATH + "/{id}/files/{fileId}")
    ResponseEntity<?> file(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id, @PathVariable("fileId") String fileId) {
        return asPerson(auth, p -> {
            Path path = rooms.file(id, p.ownerId(), fileId);
            String name = path.getFileName().toString();
            return ResponseEntity.ok().contentType(WorkspaceMediaTypes.of(name)).contentLength(Files.size(path))
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(name, StandardCharsets.UTF_8).build().toString())
                    .header("X-Content-Type-Options", "nosniff").header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(new FileSystemResource(path));
        });
    }

    @GetMapping(PATH + "/{id}/files/{fileId}/preview")
    ResponseEntity<?> filePreview(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id, @PathVariable("fileId") String fileId) {
        return asPerson(auth, p -> PreviewResponses.of(previews, rooms.file(id, p.ownerId(), fileId)));
    }

    private static final int MAX_HEAD_CHARS = 256 * 1024;

    // 받은 HTML 을 여는 주소 — 남이 만든 페이지라 앱의 출처로 열지 않고, Canvas 와 같은 갇힌 frame 의 주소를 준다. head 는 화면이 페이지보다
    // 먼저 세우는 것이다. 여는 사람 자신의 frame 에만 가므로 canvas-frames 에 맡기는 문서보다 넓은 것을 주지 않는다.
    @PostMapping(path = PATH + "/{id}/files/{fileId}/frame", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> frame(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @PathVariable("fileId") String fileId,
                            @RequestBody(required = false) JsonNode body) {
        return asPerson(auth, p -> {
            Path path = rooms.file(id, p.ownerId(), fileId);
            String name = path.getFileName().toString();
            if (!CanvasPages.framed(name)) {
                throw new Rejected("request.invalid", "only an HTML file or a mail opens as a page");
            }
            String page;
            try {
                page = CanvasPages.isPage(name) ? CsvText.decodeOrUtf8(rooms.whole(path))
                        : CanvasPages.mail(path, body == null ? null : body.path("lang").textValue());
            } catch (PreviewException e) {
                return PreviewResponses.refused(e, 0);
            }
            String head = body == null ? "" : body.path("head").asText("");
            if (head.length() > MAX_HEAD_CHARS) {
                throw new Rejected("request.invalid", "head is too long");
            }
            Optional<String> token = frames.put(p.ownerId(), CanvasPages.withHead(page, head));
            return token.<ResponseEntity<?>>map(t -> ok(new SessionApi.CanvasFrame(SessionController.PATH
                    + "/canvas-frames/" + t))).orElseGet(() -> error(HttpStatus.TOO_MANY_REQUESTS, "canvas.busy",
                    "too many pages are waiting to be opened"));
        });
    }

    // ===== 공지방 관리 =====

    @GetMapping(PATH + "/notices")
    ResponseEntity<?> notices(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, p -> ok(rooms.notices(p.ownerId())));
    }

    @GetMapping(PATH + "/notices/people")
    ResponseEntity<?> noticePeople(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @RequestParam(value = "groupId", required = false) String groupId) {
        return asPerson(auth, p -> ok(rooms.noticePeople(p.ownerId(), groupId)));
    }

    @PostMapping(path = PATH + "/notices", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> makeNotice(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @RequestBody RoomsApi.NoticeRoomInput body) {
        return asPerson(auth, p -> ok(rooms.makeNotice(p.ownerId(), body)));
    }

    @PostMapping(path = PATH + "/notices/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> changeNotice(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @PathVariable("id") String id, @RequestBody RoomsApi.NoticeRoomInput body) {
        return asPerson(auth, p -> ok(rooms.changeNotice(p.ownerId(), id, body)));
    }

    @PostMapping(path = PATH + "/notices/{id}/agent-access", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> noticeAgentAccess(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                        @PathVariable("id") String id, @RequestBody RoomsApi.AgentAccessRequest body) {
        return asPerson(auth, p -> ok(rooms.noticeAgentAccess(p.ownerId(), id, body.agentsRead())));
    }

    // ===== 공통 =====

    @FunctionalInterface
    private interface Handler {
        ResponseEntity<?> handle(PersonKey person) throws IOException;
    }

    private ResponseEntity<?> asPerson(String auth, Handler handler) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
        }
        try {
            rooms.requireOpen(person.get().userId());
            return handler.handle(person.get());
        } catch (Rejected e) {
            HttpStatus status = switch (e.code()) {
                case "session.sandboxUnavailable" -> HttpStatus.SERVICE_UNAVAILABLE;
                case "auth.forbidden", "auth.accountUnavailable", "reaction.ownMessage" -> HttpStatus.FORBIDDEN;
                case "room.agentsClosed", "room.followsGroup", "message.calledAgent", "message.recalled",
                        "message.originalGone",
                        "session.busy", "workflow.running", "files.unavailable" -> HttpStatus.CONFLICT;
                case "session.notRecorded" -> HttpStatus.SERVICE_UNAVAILABLE;
                case "file.failed" -> HttpStatus.INTERNAL_SERVER_ERROR;
                default -> e.code().endsWith(".notFound") ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST;
            };
            return error(status, e.code(), e.getMessage());
        } catch (NoRoomException e) {
            return error(HttpStatus.INSUFFICIENT_STORAGE, "file.noRoom", e.getMessage());
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "file.invalid", e.getMessage());
        } catch (IOException e) {
            // 거처의 경로가 든 글이다 — log 에만 남긴다.
            log.warn("room file request failed: {}", e.toString());
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "file.failed", "the file could not be read or written");
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return error(HttpStatus.BAD_REQUEST, "request.invalid", "body is not valid JSON");
    }

    private static int page(Integer limit) {
        return limit == null || limit < 1 ? DEFAULT_PAGE : Math.min(limit, MAX_PAGE);
    }

    private static ResponseEntity<?> ok(Object body) {
        return ResponseEntity.ok(body);
    }

    private static ResponseEntity<?> done() {
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
