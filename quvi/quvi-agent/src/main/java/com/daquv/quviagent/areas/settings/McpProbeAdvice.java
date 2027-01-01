package com.daquv.quviagent.areas.settings;

import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.contract.McpServersApi;

/** MCP Server 주소를 읽어 본 단계들을 모델이 사람에게 옮길 줄로 — 어느 단계가 어떻게 끝났고 무엇을 하면 되는가. */
final class McpProbeAdvice {

    private McpProbeAdvice() {
    }

    static List<String> stepLines(McpServersApi.McpServerProbe probe) {
        List<String> lines = new ArrayList<>();
        for (McpServersApi.ProbeStep s : probe.steps()) {
            String line = s.id() + ": " + s.state() + " (" + s.code() + (s.detail() == null ? "" : ", " + s.detail()) + ")";
            String todo = "failed".equals(s.state()) || "warning".equals(s.state()) ? todo(s.id(), s.code()) : null;
            lines.add(todo == null ? line : line + " — " + todo);
        }
        return lines;
    }

    private static String todo(String step, String code) {
        return switch (step + "." + code) {
            case "address.invalid" -> "give an absolute http or https address without a user name or password";
            case "address.loopback" -> "an address on this machine itself cannot be registered; use the machine's "
                    + "network address or service name";
            case "address.linkLocal" -> "link-local and cloud metadata addresses cannot be registered";
            case "address.quring" -> "that is this server's own address";
            case "address.taken" -> "a server is already registered at this address";
            case "reach.unreached" -> "this server could not connect; check the address, the port, that the server is "
                    + "running and that this server's network and TLS trust reach it. If only a person's PC can reach it, the person "
                    + "asks their own agent (에이전트, Agent on screen) to register it in a "
                    + "session with 「PC 경유 네트워크」 on, with their desktop app "
                    + "running and signed in";
            case "reach.partly" -> "these listed servers did not answer; calls go to the others until they do, and whether "
                    + "they name the first listed address as their 'resource' was not checked";
            case "metadata.notFound" -> "the server answered but publishes no /.well-known/oauth-protected-resource; "
                    + "it must publish its protected resource metadata (RFC 9728), or the address is not the MCP "
                    + "endpoint";
            case "metadata.malformed" -> "the server's protected resource metadata is not valid; it must be JSON "
                    + "naming a 'resource'";
            case "resource.mismatch" -> "the metadata names another resource than this address (of several listed servers, each must name "
                    + "the first); use the address the "
                    + "metadata names or fix the server's 'resource'";
            case "authorization.none" -> "the server names no authorization server, so people cannot consent to it";
            case "authorization.forbidden" -> "the server names an authorization server at an address this server never "
                    + "reads (loopback, link-local or this server's own), so people cannot consent to it";
            case "authorization.unreadable" -> "the authorization server's metadata could not be read; people may not be "
                    + "able to consent";
            case "authorization.incomplete" -> "the authorization server's metadata lacks authorization or token "
                    + "endpoints";
            case "authorization.noPkce" -> "the authorization server does not support PKCE S256, so this server will "
                    + "not use it";
            case "authorization.noRegistration" -> "the authorization server accepts neither dynamic client "
                    + "registration nor client metadata documents; it may accept only a client registered in advance, "
                    + "which this server cannot hold yet";
            default -> null;
        };
    }
}
