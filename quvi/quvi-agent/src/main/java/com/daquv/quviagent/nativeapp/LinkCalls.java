package com.daquv.quviagent.nativeapp;

/**
 * {@code run_call} on a link — the person approved, in this app, a PC call whose run quring keeps (a {@code password} domain's,
 * RD-I31), and asks it to run now, over this link. Answered {@code run_result} when it has ended.
 *
 * <p>Contract: returns at once; the run goes on elsewhere and its result is stored as the app's would be.
 */
public interface LinkCalls {

    void runCall(AppLink link, String callId);
}
