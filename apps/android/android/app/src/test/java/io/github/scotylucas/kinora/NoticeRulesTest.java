package io.github.scotylucas.kinora;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.scotylucas.kinora.NoticeRules.Outcome;
import org.junit.Test;

public class NoticeRulesTest {
    @Test
    public void olderServersSentenceStays() {
        assertEquals("Anna kérte: Mátrix", NoticeRules.line("", "", "Anna kérte: Mátrix"));
        assertEquals("Anna kérte: Mátrix", NoticeRules.expanded(null, "x", " Anna kérte: Mátrix "));
        assertEquals("", NoticeRules.line(null, null, null));
    }

    @Test
    public void newerLayoutSaysWhatHappenedFirst() {
        assertEquals("Kérés elutasítva\n„már megvan”", NoticeRules.expanded("Kérés elutasítva", "„már megvan”", "hosszú mondat"));
        assertEquals("Kérés elutasítva · „már megvan”", NoticeRules.line("Kérés elutasítva", "„már megvan”", "hosszú mondat"));
        assertEquals("Új kérés\nAnna kérte", NoticeRules.expanded("Új kérés", " ", "Anna kérte"));
        assertEquals("Új kérés", NoticeRules.line("Új kérés", "", ""));
        assertEquals("a · b c", NoticeRules.line("a", "b\nc", ""));
    }

    @Test
    public void onlyANamedNewRequestHasButtons() {
        assertTrue(NoticeRules.decidable("request_new", 7));
        assertFalse(NoticeRules.decidable("request_new", 0));
        assertFalse(NoticeRules.decidable("request_available", 7));
        assertFalse(NoticeRules.decidable(null, 7));
    }

    @Test
    public void decisionAddresses() {
        assertEquals("/api/admin/acquire/requests/7/approve", NoticeRules.path(7, true));
        assertEquals("/api/admin/acquire/requests/7/deny", NoticeRules.path(7, false));
    }

    @Test
    public void onlyASuccessCountsAsDecided() {
        assertEquals(Outcome.DONE, NoticeRules.outcome(200));
        assertEquals(Outcome.DECIDED, NoticeRules.outcome(409));
        assertEquals(Outcome.DECIDED, NoticeRules.outcome(404));
        assertEquals(Outcome.FORBIDDEN, NoticeRules.outcome(403));
        assertEquals(Outcome.SIGNED_OUT, NoticeRules.outcome(401));
        assertEquals(Outcome.UNREACHABLE, NoticeRules.outcome(0));
        for (int s : new int[] {302, 400, 500, 503}) assertEquals(Outcome.FAILED, NoticeRules.outcome(s));
    }
}
