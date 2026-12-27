package io.github.scotylucas.kinora;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import org.json.JSONObject;

/**
 * Jóváhagyás / Elutasítás on a new request's notification: decides it in the background with the session the
 * web client has on the server the notification came from, never on another one. Done, the notification says so
 * for a few seconds; failed, it says why, and the request still waits on the Requests page.
 */
public class DecideReceiver extends BroadcastReceiver {
    private static final String ORIGIN = "origin", REQ = "req", APPROVE = "approve", TITLE = "title", TAG = "tag", ID = "id", NOTE = "note";
    private static final long RESULT_MS = 8000;

    static void addButtons(Context ctx, Notification.Builder b, String origin, long req, String title, String tag, int id) {
        b.addAction(button(ctx, R.string.request_approve, intent(ctx, origin, req, true, title, tag, id), null));
        b.addAction(button(ctx, R.string.request_deny, intent(ctx, origin, req, false, title, tag, id),
                new RemoteInput.Builder(NOTE).setLabel(ctx.getString(R.string.request_reason)).build()));
    }

    private static Notification.Action button(Context ctx, int label, Intent i, RemoteInput input) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (input == null) flags |= PendingIntent.FLAG_IMMUTABLE;
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE; // the reason is written into it
        Notification.Action.Builder a = new Notification.Action.Builder(null, ctx.getString(label), PendingIntent.getBroadcast(ctx, 0, i, flags));
        if (input != null) a.addRemoteInput(input);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) a.setAuthenticationRequired(true); // older ones: onReceive
        return a.build();
    }

    private static Intent intent(Context ctx, String origin, long req, boolean approve, String title, String tag, int id) {
        return new Intent(ctx, DecideReceiver.class)
                // the address only tells the buttons of different requests and servers apart
                .setData(new Uri.Builder().scheme("kinora-decide").authority("request").appendPath(origin)
                        .appendPath(String.valueOf(req)).appendPath(String.valueOf(approve)).build())
                .putExtra(ORIGIN, origin).putExtra(REQ, req).putExtra(APPROVE, approve)
                .putExtra(TITLE, title).putExtra(TAG, tag).putExtra(ID, id);
    }

    @Override
    public void onReceive(Context context, Intent i) {
        Context ctx = context.getApplicationContext();
        long req = i.getLongExtra(REQ, 0);
        String origin = i.getStringExtra(ORIGIN);
        if (req <= 0 || origin == null) return;
        boolean approve = i.getBooleanExtra(APPROVE, false);
        KeyguardManager lock = ctx.getSystemService(KeyguardManager.class);
        if (lock != null && lock.isDeviceLocked()) { // before Android 12 the buttons work on the lock screen too
            fail(ctx, i, approve, ctx.getString(R.string.request_err_locked), false);
            return;
        }
        Bundle typed = RemoteInput.getResultsFromIntent(i);
        CharSequence note = typed == null ? null : typed.getCharSequence(NOTE);
        String reason = note == null ? "" : note.toString().trim();
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                decide(ctx, i, origin, req, approve, reason);
            } finally {
                pending.finish();
            }
        }).start();
    }

    private static void decide(Context ctx, Intent i, String origin, long req, boolean approve, String reason) {
        Api api = Api.open(origin);
        if (api == null) {
            fail(ctx, i, approve, ctx.getString(R.string.request_err_server), true);
            return;
        }
        int status = 0;
        try {
            JSONObject body = new JSONObject();
            if (!approve && !reason.isEmpty()) body.put("note", reason);
            api.post(NoticeRules.path(req, approve), body);
            status = 200;
        } catch (Api.HttpError e) {
            status = e.status;
        } catch (Exception e) {
            // no answer
        }
        switch (NoticeRules.outcome(status)) {
            case DONE:
                String done = ctx.getString(approve ? R.string.request_approved : R.string.request_denied);
                // replaced rather than removed: Android keeps a notification with a typed answer until it is updated
                show(ctx, i.getStringExtra(TAG), i.getIntExtra(ID, 0), SyncJob.builder(ctx)
                        .setContentTitle(i.getStringExtra(TITLE)).setContentText(done).setOnlyAlertOnce(true)
                        .setTimeoutAfter(RESULT_MS).setContentIntent(requests(ctx)));
                break;
            case DECIDED: fail(ctx, i, approve, ctx.getString(R.string.request_err_decided), true); break;
            case FORBIDDEN: fail(ctx, i, approve, ctx.getString(R.string.request_err_admin), true); break;
            case SIGNED_OUT: fail(ctx, i, approve, ctx.getString(R.string.request_err_server), true); break;
            case UNREACHABLE: fail(ctx, i, approve, ctx.getString(R.string.request_err_offline), true); break;
            default: fail(ctx, i, approve, ctx.getString(R.string.request_err_status, status), true);
        }
    }

    /** Says why it did not work: in the notification's place, or beside it when its buttons can be tried again. */
    private static void fail(Context ctx, Intent i, boolean approve, String why, boolean replace) {
        String tag = i.getStringExtra(TAG), text = i.getStringExtra(TITLE) + "\n" + why;
        show(ctx, replace ? tag : (tag == null ? "" : tag) + ".failed", i.getIntExtra(ID, 0), SyncJob.builder(ctx)
                .setContentTitle(ctx.getString(approve ? R.string.request_approve_failed : R.string.request_deny_failed))
                .setContentText(why).setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(requests(ctx)));
    }

    private static PendingIntent requests(Context ctx) {
        return SyncJob.open(ctx, Uri.parse(Links.ofNotification("#/requests", 0)), 0);
    }

    private static void show(Context ctx, String tag, int id, Notification.Builder b) {
        ctx.getSystemService(NotificationManager.class).notify(tag, id, b.build());
    }
}
