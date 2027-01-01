package com.daquv.quviagent.session;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.PeerForward;
import com.daquv.quviagent.coordination.RequestOwner;
import com.daquv.quviagent.support.RoutedPath;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * 두 인스턴스가 함께 도는 동안 요청을 그 일을 쥔 인스턴스로 보낸다: 도는 턴이 있는 대화에 쓰는 요청은 그 턴을 돌리는 쪽으로, 나머지 쓰기는
 * 새 턴을 여는 쪽으로. 읽기는 DB 를 보므로 어디서나 답한다. 인스턴스가 하나인 배포에는 서지 않는다.
 *
 * <p>계약: 쥔 쪽에 닿지 못하면 여기서 대신 하지 않고 거절한다 — 같은 턴이 둘이 되느니 사람이 다시 보낸다. 멈추기는 여기서 받는다:
 * 멈추라 했다는 것을 적어 두면 끊긴 턴이 이어지지 않는다. DB 로 답할 수 있는 읽기({@link RequestOwner#readableAnywhere})도 여기서 답한다.
 */
@Slf4j
final class ForwardFilter extends OncePerRequestFilter {

    /** 요청에 붙는 표시 — 사람의 멈추기를 넘겼는데 답을 받지 못했다. 신원은 컨트롤러가 검증하므로 멈추라 한 것도 거기서 적는다. */
    static final String STOP_UNANSWERED = "com.daquv.quviagent.session.stopUnanswered";

    private static final Pattern CONVERSATION = Pattern.compile("^/api/(?:sessions|rooms)/([A-Za-z0-9._:~-]+)(/.*)?$");

    static final String ANSWER_LOST_CODE = "server.answerLost";
    static final String ANSWER_LOST = "the request was passed to the server that runs this conversation, but its answer was lost; "
            + "look at the conversation before you send it again";

    private final InstanceRole role;
    private final AgentInstance self;
    private final PeerForward peers;
    private final SessionService sessions;
    private final TurnPlace place;
    private final List<RequestOwner> owners;
    private final ObjectMapper json;

    ForwardFilter(InstanceRole role, AgentInstance self, PeerForward peers, SessionService sessions, TurnPlace place,
                  List<RequestOwner> owners, ObjectMapper json) {
        this.role = role;
        this.self = self;
        this.peers = peers;
        this.sessions = sessions;
        this.place = place;
        this.owners = owners;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (PeerForward.forwarded(request)) {
            chain.doFilter(request, response);
            return;
        }
        Optional<AgentInstance> owner = owners.stream().map(o -> o.of(request)).flatMap(Optional::stream).findFirst();
        String path = RoutedPath.of(request);
        boolean write = "POST".equals(request.getMethod()) && path.startsWith("/api/");
        Matcher conversation = CONVERSATION.matcher(path);
        boolean about = write && conversation.matches();
        if (owner.isEmpty() && about) {
            owner = sessions.turnRunning(conversation.group(1)) ? Optional.of(self) : place.elsewhere(conversation.group(1));
        }
        if (owner.isPresent()) {
            AgentInstance o = owner.get();
            Optional<URI> address = o.instanceId().equals(self.instanceId()) && o.bootId().equals(self.bootId())
                    ? Optional.empty() : role.addressOf(o.instanceId(), o.bootId());
            boolean stop = about && "/interrupt".equals(conversation.group(2));
            // 주소가 없으면 여기이거나 이미 죽은 프로세스다 — 죽은 것의 턴은 다음 말이 이어받는다.
            if (address.isEmpty()) {
                chain.doFilter(request, response);
            } else {
                Sent sent = sent(address.get(), request, response);
                boolean readHere = sent == Sent.UNREACHED && owners.stream().anyMatch(w -> w.readableAnywhere(request));
                if (stop && sent != Sent.ANSWERED || readHere) {
                    if (sent == Sent.ANSWER_LOST) {
                        request.setAttribute(STOP_UNANSWERED, true);
                    }
                    chain.doFilter(request, response);
                } else {
                    refuseUnanswered(sent, response, HttpStatus.CONFLICT, "session.busy", TurnPlace.busy().getMessage());
                }
            }
            return;
        }
        if (!write || role.opensTurns()) {
            chain.doFilter(request, response);
            return;
        }
        Optional<URI> holder = role.addressOfHolder();
        refuseUnanswered(holder.isEmpty() ? Sent.UNREACHED : sent(holder.get(), request, response), response,
                HttpStatus.SERVICE_UNAVAILABLE, "server.switching", "the server is being replaced; try again shortly");
    }

    /** {@link #ANSWERED} 가 아니면 답은 아직 쓰지 않았다. {@link #ANSWER_LOST} 는 저쪽이 했는지 모른다. */
    private enum Sent { ANSWERED, UNREACHED, ANSWER_LOST }

    private Sent sent(URI peer, HttpServletRequest request, HttpServletResponse response) throws IOException {
        try {
            peers.send(peer, request, response);
            return Sent.ANSWERED;
        } catch (PeerForward.Unreached e) {
            log.warn("[instance] {} {}: {}", request.getMethod(), request.getRequestURI(), e.getMessage());
            return Sent.UNREACHED;
        } catch (IOException e) {
            if (response.isCommitted()) {
                throw e;
            }
            log.warn("[instance] {} {} was sent on but its answer was lost: {}", request.getMethod(), request.getRequestURI(),
                    e.toString());
            response.reset();
            return Sent.ANSWER_LOST;
        }
    }

    /** @param code 닿지 못했을 때의 거절 */
    private void refuseUnanswered(Sent sent, HttpServletResponse response, HttpStatus status, String code, String message)
            throws IOException {
        if (sent == Sent.UNREACHED) {
            refuse(response, status, code, message);
        } else if (sent == Sent.ANSWER_LOST) {
            refuse(response, HttpStatus.GATEWAY_TIMEOUT, ANSWER_LOST_CODE, ANSWER_LOST);
        }
    }

    private void refuse(HttpServletResponse response, HttpStatus status, String code, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(json.writeValueAsString(new ErrorEnvelope(code, message, true, null)));
    }
}
