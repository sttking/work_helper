package com.daquv.quviagent.support;

/**
 * 일 하나가 사람의 답을 기다린 시간 — 그 일의 제한 시간은 이만큼 서 있는다. 서브에이전트처럼 일 안에서 일이 도는 동안의 기다림은 바깥 일의
 * 것이기도 하다.
 *
 * <p>계약: 모든 메서드는 어느 스레드에서든 부른다. 지금 일은 스레드에 묶이고, 다른 스레드로 건널 때는 {@link ThreadContextSnapshot} 이 옮긴다.
 */
public final class PersonWait {

    private static final ThreadLocal<PersonWait> CURRENT = new ThreadLocal<>();

    private final PersonWait outer;
    private int waiting;
    private long since;
    private long waited;

    private PersonWait(PersonWait outer) {
        this.outer = outer;
    }

    /** 지금 스레드의 일. 없으면 null. */
    public static PersonWait current() {
        return CURRENT.get();
    }

    /** 지금 스레드의 일 안에서 새로 시작하는 일. */
    public static PersonWait inCurrent() {
        return new PersonWait(CURRENT.get());
    }

    /** 반환 핸들은 try-with-resources 로 닫는다. */
    public ThreadContextSnapshot.Binding bind() {
        return bind(this);
    }

    static ThreadContextSnapshot.Binding bind(PersonWait wait) {
        PersonWait previous = CURRENT.get();
        set(wait);
        return () -> set(previous);
    }

    /** 지금 스레드의 일이 사람을 기다리기 시작한다 — 반환 핸들을 try-with-resources 로 닫을 때까지 센다. */
    public static ThreadContextSnapshot.Binding started() {
        PersonWait innermost = CURRENT.get();
        for (PersonWait w = innermost; w != null; w = w.outer) {
            w.begin();
        }
        return () -> {
            for (PersonWait w = innermost; w != null; w = w.outer) {
                w.end();
            }
        };
    }

    /** 지금까지 기다린 시간 — 기다리는 중이면 계속 는다. */
    public synchronized long nanos() {
        return waited + (waiting > 0 ? System.nanoTime() - since : 0);
    }

    /** 지금 사람의 답을 기다리는 중인가. */
    public synchronized boolean waiting() {
        return waiting > 0;
    }

    private synchronized void begin() {
        if (waiting++ == 0) {
            since = System.nanoTime();
        }
    }

    private synchronized void end() {
        if (--waiting == 0) {
            waited += System.nanoTime() - since;
        }
    }

    private static void set(PersonWait wait) {
        if (wait == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(wait);
        }
    }
}
