package com.daquv.quviagent.words;

import java.io.IOException;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.issuer.AuthCookies;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * Answers every request in the language of who sent it, the deployment's where that is not known. It chooses words only: what the
 * request may do is still each path's own check, and a request that says no sentence is not looked up.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class LanguageFilter extends OncePerRequestFilter {

    private final ObjectProvider<IdentityVerifier> identity;
    private final ObjectProvider<LoginSessions> sessions;
    private final PersonLanguage languages;

    LanguageFilter(ObjectProvider<IdentityVerifier> identity, ObjectProvider<LoginSessions> sessions, PersonLanguage languages) {
        this.identity = identity;
        this.sessions = sessions;
        this.languages = languages;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try (Words.Scope spoken = Words.speak(() -> languageOf(request))) {
            chain.doFilter(request, response);
        }
    }

    private String languageOf(HttpServletRequest request) {
        try {
            return languages.of(personOf(request).orElse(null));
        } catch (RuntimeException e) {
            log.warn("the language of a request was not read: {}", e.toString());
            return languages.of(null);
        }
    }

    private Optional<String> personOf(HttpServletRequest request) {
        IdentityVerifier verifier = identity.getIfUnique();
        Optional<String> person = verifier == null ? Optional.empty()
                : verifier.verify(request.getHeader(HttpHeaders.AUTHORIZATION)).map(PersonKey::userId);
        LoginSessions logins = sessions.getIfUnique();
        if (person.isPresent() || logins == null || request.getCookies() == null) {
            return person;
        }
        for (Cookie cookie : request.getCookies()) {
            if (AuthCookies.LOGIN.equals(cookie.getName())) {
                return logins.peek(cookie.getValue());
            }
        }
        return Optional.empty();
    }
}
