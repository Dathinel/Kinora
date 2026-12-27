package io.github.scotylucas.kinora;

/**
 * What HandOffJob does with a title the device wants but does not have yet, without Android types
 * (unit-tested on the JVM). The web client's deviceHandOff() (web/static/app.js) follows the same rules.
 */
final class HandOffRules {
    private HandOffRules() {}

    enum Step { WAIT, ASK, START, FAIL }

    /**
     * Files the device fetches at once. The link of a file is valid for hours only, so a season goes over
     * a few episodes at a time, each with a fresh link.
     */
    static final int MAX_RUNNING = 3;

    /** How often an expired link is replaced before the download counts as failed. */
    static final int MAX_RENEWALS = 3;

    /**
     * @param quality   what was asked for; "original" is not prepared, asking for it gives the link at once
     * @param jobStatus the server's job with the item's key: queued | running | done | error, null when it has none
     * @param hasUrl    the job came with the link of its file
     * @param mayAsk    the profile in use is one of the item's owners
     * @param running   files the device is fetching now
     */
    static Step next(String quality, String jobStatus, boolean hasUrl, boolean mayAsk, int running) {
        boolean room = running < MAX_RUNNING;
        if (jobStatus == null) return mayAsk && (room || !"original".equals(quality)) ? Step.ASK : Step.WAIT;
        if ("error".equals(jobStatus)) return Step.FAIL;
        return "done".equals(jobStatus) && hasUrl && room ? Step.START : Step.WAIT;
    }

    /** The server's answer to asking: will it be the same next time (gone, unknown quality), or is it worth another try? */
    static boolean refusedForGood(int httpStatus) {
        return httpStatus == 400 || httpStatus == 404 || httpStatus == 410;
    }

    /** The DownloadManager failed because the link expired: a new one is worth asking for. */
    static boolean renew(int reason, int renewals) {
        return reason == 401 && renewals < MAX_RENEWALS;
    }

    /** Time to the next look, after so many looks without anything new: often at first, then ever less. */
    static long delayMs(int idleLooks) {
        return (idleLooks < 10 ? 1 : idleLooks < 30 ? 3 : 15) * 60_000L;
    }
}
