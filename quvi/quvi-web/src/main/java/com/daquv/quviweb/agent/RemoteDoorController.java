package com.daquv.quviweb.agent;

import java.io.IOException;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * The remote calls' paths — the sandbox's {@code ssh}, {@code scp} and {@code secret} (RD-C2, RD-C3), handed to the agent as they
 * came, with the conversation's token; the agent judges the token and every gate. Answered only on the door's own port
 * ({@link RemoteDoorListenerConfig}).
 */
@Controller
public class RemoteDoorController {

    /** {@code scp}'s push: a 20 MB file as base64, and 64 KiB for the rest (RD-A20) — the agent reads it to the same bound. */
    static final long PUSH_BODY_MAX = (20L * 1024 * 1024 + 2) / 3 * 4 + 64 * 1024;

    private final AgentProxy proxy;
    private final AgentProxySettings settings;

    public RemoteDoorController(AgentProxy proxy, AgentProxySettings settings) {
        this.proxy = proxy;
        this.settings = settings;
    }

    @PostMapping({"/remote/exec", "/remote/pull", "/remote/secret"})
    public void make(HttpServletRequest request, HttpServletResponse response) throws IOException {
        proxy.forward(request, response);
    }

    @PostMapping("/remote/push")
    public void push(HttpServletRequest request, HttpServletResponse response) throws IOException {
        proxy.forward(request, response, Math.max(PUSH_BODY_MAX, settings.maxRequestBytes()));
    }

    @GetMapping({"/remote/calls/{id}", "/remote/dirs"})
    public void read(HttpServletRequest request, HttpServletResponse response) throws IOException {
        proxy.forward(request, response);
    }
}
