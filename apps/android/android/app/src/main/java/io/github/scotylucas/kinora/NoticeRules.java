package io.github.scotylucas.kinora;

/**
 * What a notification says and what its buttons may do, in plain Java (unit tested without a device).
 * The same layout and buttons as on iPhone (PushPresentation.swift).
 */
final class NoticeRules {
    private NoticeRules() {}

    /** How deciding a request ended. */
    enum Outcome { DONE, DECIDED, FORBIDDEN, SIGNED_OUT, UNREACHABLE, FAILED }

    /** The line under the title while the notification is closed. */
    static String line(String sub, String text, String body) {
        return expanded(sub, text, body).replaceFirst("\\s*\\n\\s*", " · ").replaceAll("\\s*\\n\\s*", " ");
    }

    /** The opened notification. Servers since 1.2.2 send what happened (sub) and a short text; before that a sentence. */
    static String expanded(String sub, String text, String body) {
        String s = clean(sub), t = clean(text), b = clean(body);
        if (s.isEmpty()) return b;
        String rest = t.isEmpty() ? b : t;
        return rest.isEmpty() ? s : s + "\n" + rest;
    }

    /** Jóváhagyás and Elutasítás: only for a new request the server named. */
    static boolean decidable(String type, long req) {
        return "request_new".equals(type) && req > 0;
    }

    static String path(long req, boolean approve) {
        return "/api/admin/acquire/requests/" + req + (approve ? "/approve" : "/deny");
    }

    /** The server's answer; 0 when there was none. */
    static Outcome outcome(int status) {
        if (status >= 200 && status < 300) return Outcome.DONE;
        switch (status) {
            case 0: return Outcome.UNREACHABLE;
            case 401: return Outcome.SIGNED_OUT;
            case 403: return Outcome.FORBIDDEN;
            case 404: // withdrawn meanwhile
            case 409: return Outcome.DECIDED;
            default: return Outcome.FAILED;
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }
}
