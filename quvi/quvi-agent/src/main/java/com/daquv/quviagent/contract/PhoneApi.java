package com.daquv.quviagent.contract;

/** Bodies of {@code /api/auth/phone} — the phone app registers itself for notifications under its own sign-in session. */
public final class PhoneApi {

    private PhoneApi() {
    }

    /**
     * @param key     what this installation opens its notification link with, made by the app; it prints {@code [hidden]}
     * @param name    the phone's model, to tell one phone from another
     * @param canShow whether the phone lets the app show notifications now
     */
    @WireRecord
    public record Registration(String platform, String key, String name, Boolean canShow) {
        @Override
        public String toString() {
            return "Registration[platform=" + platform + ", canShow=" + canShow + ", key=[hidden]]";
        }
    }

    /** @param user the person the phone now belongs to: the app names them on the log lines it sends */
    @WireRecord
    public record Registered(boolean ok, String user) {
    }
}
