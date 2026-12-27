package io.github.scotylucas.kinora;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.scotylucas.kinora.HandOffRules.Step;
import org.junit.Test;

public class HandOffRulesTest {
    @Test
    public void finishedFileStartsWhenThereIsRoom() {
        assertEquals(Step.START, HandOffRules.next("720p", "done", true, true, 0));
        assertEquals(Step.START, HandOffRules.next("720p", "done", true, false, HandOffRules.MAX_RUNNING - 1));
        assertEquals(Step.WAIT, HandOffRules.next("720p", "done", true, true, HandOffRules.MAX_RUNNING));
        assertEquals(Step.WAIT, HandOffRules.next("720p", "done", false, true, 0));
    }

    @Test
    public void unfinishedJobWaitsAndFailedOneFails() {
        assertEquals(Step.WAIT, HandOffRules.next("720p", "queued", false, true, 0));
        assertEquals(Step.WAIT, HandOffRules.next("720p", "running", false, true, 0));
        assertEquals(Step.FAIL, HandOffRules.next("720p", "error", false, true, 0));
    }

    @Test
    public void unknownJobIsAskedForOnlyByAnOwner() {
        assertEquals(Step.ASK, HandOffRules.next("720p", null, false, true, 0));
        assertEquals(Step.WAIT, HandOffRules.next("720p", null, false, false, 0));
        // preparing takes time, so it is asked for early; the original starts at once and needs room
        assertEquals(Step.ASK, HandOffRules.next("720p", null, false, true, HandOffRules.MAX_RUNNING));
        assertEquals(Step.WAIT, HandOffRules.next("original", null, false, true, HandOffRules.MAX_RUNNING));
        assertEquals(Step.ASK, HandOffRules.next("original", null, false, true, 0));
    }

    @Test
    public void onlyLastingRefusalsEndADownload() {
        for (int s : new int[] {400, 404, 410}) assertTrue(HandOffRules.refusedForGood(s));
        for (int s : new int[] {0, 401, 403, 429, 500, 502, 503}) assertFalse(HandOffRules.refusedForGood(s));
    }

    @Test
    public void expiredLinkIsRenewedAFewTimes() {
        assertTrue(HandOffRules.renew(401, 0));
        assertTrue(HandOffRules.renew(401, HandOffRules.MAX_RENEWALS - 1));
        assertFalse(HandOffRules.renew(401, HandOffRules.MAX_RENEWALS));
        assertFalse(HandOffRules.renew(404, 0));
    }

    @Test
    public void looksGetRarerWhileNothingHappens() {
        assertEquals(60_000L, HandOffRules.delayMs(0));
        assertEquals(180_000L, HandOffRules.delayMs(10));
        assertEquals(900_000L, HandOffRules.delayMs(30));
        assertEquals(900_000L, HandOffRules.delayMs(5000));
    }
}
