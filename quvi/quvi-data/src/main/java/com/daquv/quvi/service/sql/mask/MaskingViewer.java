package com.daquv.quvi.service.sql.mask;

import java.util.Collection;
import java.util.function.Supplier;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;

/**
 * Masking 이 보는 사람을 가르는 유일한 자리 — 운영자는 Universe Admin·System Admin 이고, 그 밖의 역할(Semantic Layer
 * 역할·Auditor 포함)과 역할을 모르는 사람은 customer 다. 출구마다 이 판정을 다시 짜면 "운영자" 의 뜻이 출구마다 갈린다.
 *
 * <p>관리 화면 묶음 안에서 도는 일(Eval·Trace 요청, agent turn)은 그 묶음을 {@link #within}·{@link #set} 으로 스레드에 세운다.
 * 세워진 동안의 판정은 Masking Exception 을 거친다 — {@link #currentIsOperator()} 만 아는 출구도 "가림" 예외를 받는다.
 * 판정이 아니라 묶음을 세우는 이유: 신원이 묶음보다 늦게 서는 경로(MCP)가 있다. 판정은 읽는 순간의 신원으로 낸다.
 */
public final class MaskingViewer {

    /** (묶음, userId, 펼친 역할) → 판정. Spring 이 뜨지 않은 단위 테스트에서는 없다 — 그때는 역할의 기본 판정이다. */
    public interface ExceptionLookup {
        MaskingView viewOf(AdminScreenGroup group, String userId, Collection<QuviRole> roles);
    }

    /**
     * 스레드에 세운 관리 화면 묶음. {@code persists} 면 그 일이 내보내는 것이 영속 기록도 된다(콘솔 agent 대화) — 원본 예외는
     * 역할의 기본 판정으로 내려간다. 영속 기록에는 원본을 두지 않는다.
     */
    public record Scope(AdminScreenGroup group, boolean persists) {}

    private static final ThreadLocal<Scope> SCOPE = new ThreadLocal<>();
    private static volatile ExceptionLookup lookup;

    private MaskingViewer() {
    }

    static void useExceptions(ExceptionLookup exceptions) {
        lookup = exceptions;
    }

    static ExceptionLookup exceptions() {
        return lookup;
    }

    /** null·빈 집합은 customer. */
    public static boolean isOperator(Collection<QuviRole> roles) {
        return roles != null && (roles.contains(QuviRole.UNIVERSE_ADMIN) || roles.contains(QuviRole.SYSTEM_ADMIN));
    }

    /** 요청 스레드의 주체 — SecurityContext 가 없는 스레드(완료 콜백 등)에서는 customer 로 읽힌다. */
    public static boolean currentIsOperator() {
        return currentView().operatorVerdict();
    }

    /** 세워진 묶음이 있으면 그 묶음의 Masking Exception 을 거친 판정, 없으면 역할의 기본 판정. */
    public static MaskingView currentView() {
        Scope scope = SCOPE.get();
        if (scope == null) {
            return MaskingView.defaultOf(AuthContext.hasUniverseAdminAccess());
        }
        Collection<QuviRole> roles = AuthContext.getCurrentRoles();
        return unlessPersisted(viewFor(scope.group(), AuthContext.getCurrentUserIdOrNull(), roles), scope, roles);
    }

    /** 신원을 인자로 받는 출구(Trace 처럼 요청자를 따로 넘기는 것)용. 영속 기록이 되지 않는 출구만 부른다. */
    public static MaskingView viewFor(AdminScreenGroup group, String userId, Collection<QuviRole> roles) {
        ExceptionLookup exceptions = lookup;
        return exceptions == null ? MaskingView.defaultOf(isOperator(roles)) : exceptions.viewOf(group, userId, roles);
    }

    /**
     * {@link #viewFor} 에 스레드에 세운 묶음의 영속 여부를 더한다 — 운영자 화면과 operator tool 이 같은 길로 읽는 출구용. 영속
     * 기록이 되는 묶음(agent turn) 안이면 원본 예외가 역할의 기본 판정으로 내려간다.
     */
    public static MaskingView viewForCurrentScope(AdminScreenGroup group, String userId, Collection<QuviRole> roles) {
        return unlessPersisted(viewFor(group, userId, roles), SCOPE.get(), roles);
    }

    private static MaskingView unlessPersisted(MaskingView view, Scope scope, Collection<QuviRole> roles) {
        return scope != null && scope.persists() && view == MaskingView.ORIGINAL
                ? MaskingView.defaultOf(isOperator(roles)) : view;
    }

    /** 세워진 묶음 — 풀을 건널 때 신원과 함께 옮긴다. */
    public static Scope currentScope() {
        return SCOPE.get();
    }

    /** {@code scope} 를 세운 채 {@code work} 를 돌린다. 끝나면 앞의 것으로 되돌린다. */
    public static <T> T within(Scope scope, Supplier<T> work) {
        Scope previous = SCOPE.get();
        set(scope);
        try {
            return work.get();
        } finally {
            set(previous);
        }
    }

    /** 요청 하나의 앞뒤처럼 감쌀 수 없는 자리용 — 끝에서 반드시 {@code set(null)} 한다. */
    public static void set(Scope scope) {
        if (scope == null) SCOPE.remove();
        else SCOPE.set(scope);
    }
}
