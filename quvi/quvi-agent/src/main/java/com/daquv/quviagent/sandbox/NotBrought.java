package com.daquv.quviagent.sandbox;

import java.util.Locale;

/**
 * 컨테이너가 {@code outputs/} 에 썼지만 작업 공간으로 나오지 못한 파일 — 사람에게 닿지 않는다. 그대로 있는 동안 맞출 때마다 같은 값으로 다시
 * 나온다.
 *
 * @param name       작업 공간 기준 이름. {@link Reason#UNAVAILABLE} 이고 어느 파일인지 모르면 null
 * @param limitBytes {@link Reason#TOO_LARGE} 일 때만 있다. 아니면 0
 * @param version    파일이 다시 쓰이면 달라지는 값
 * @param unnamed    이름을 하나씩 대지 않고 이 한 줄로 묶은 파일의 수. 파일 하나를 말하는 줄이면 0
 */
public record NotBrought(String name, Reason reason, long sizeBytes, long limitBytes, String version, int unnamed) {

    public NotBrought(String name, Reason reason, long sizeBytes, long limitBytes, String version) {
        this(name, reason, sizeBytes, limitBytes, version, 0);
    }

    public enum Reason {
        TOO_LARGE,
        /** 서버의 디스크에 남겨 둘 공간이 모자란다. */
        NO_ROOM,
        /** 작업 공간의 파일이 가질 수 없는 이름이다. */
        NAME,
        REFUSED,
        /** 컨테이너 사용자가 읽지 못하는 파일이거나 폴더다 — 폴더면 그 안에 무엇이 있는지 모른다. */
        UNREADABLE,
        /** 그 사이 사람이 고쳐 저장해 사람의 것이 섰다. 컨테이너가 쓴 것은 앞 판으로 남았다. */
        CHANGED_BY_PERSON,
        /** 지금은 꺼내지 못했다. */
        UNAVAILABLE
    }

    static NotBrought unavailable() {
        return new NotBrought(null, Reason.UNAVAILABLE, 0, 0, "");
    }

    /** 모델이 읽는 한 줄. */
    public String note() {
        return switch (reason) {
            case TOO_LARGE -> "[not brought out of the sandbox: " + name + " — over the file size limit (" + megabytes(sizeBytes)
                    + ", the limit is " + megabytes(limitBytes) + ")]";
            case NO_ROOM -> "[not brought out of the sandbox: " + name + " — the server's storage is short of free space]";
            case NAME -> "[not brought out of the sandbox: " + name + " — the name is not one a workspace file can have]";
            case REFUSED -> "[not brought out of the sandbox: " + name + " — the workspace refused it]";
            case UNREADABLE -> "[not brought out of the sandbox: " + name + " — its permissions do not let you read it. Give yourself "
                    + "read access (for a folder, also execute) if the person is to have what is in it]";
            case CHANGED_BY_PERSON -> "[" + name + " was edited by the person in the Canvas while you worked, and theirs stands. "
                    + "What you wrote is the latest of its versions in the folder \"earlier versions\" — read the file again and "
                    + "put your change into it]";
            case UNAVAILABLE -> name != null ? "[" + name + " could not be brought out of the sandbox now; it is still in it]"
                    : "[the files this command wrote could not be brought out of the sandbox now; they are still in it]";
        };
    }

    public static String megabytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }
}
