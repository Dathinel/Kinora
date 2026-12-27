package io.github.scotylucas.kinora;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.PersistableBundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Carries on with the downloads to the device when the web client is not open: asks the server for the titles
 * that are still to be prepared, and gives the finished files to the DownloadManager (OfflineStore.start).
 *
 * It runs only while a title is waiting, looks again every 1, 3, then 15 minutes (HandOffRules.delayMs; Android
 * may put it off while the phone sleeps), and right after a file has arrived. It uses the session the web client
 * has on that server, only at addresses the launcher registered for the server the download belongs to.
 */
public class HandOffJob extends JobService {
    // two ids that take turns: scheduling a job under its own id would stop the one that is running
    private static final int JOB_A = 3;
    private static final int JOB_B = 4;
    private static final String IDLE = "idle";
    private static final int MAX_SUBS = 10;

    private static volatile boolean running;

    /** Look as soon as there is a network, if a title is waiting. */
    static void kick(Context ctx) {
        if (running || !OfflineStore.get(ctx).hasWaiting()) return;
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        if (js != null) js.cancel(JOB_B);
        schedule(ctx, JOB_A, 0, 0);
    }

    private static void schedule(Context ctx, int id, int idle, long delay) {
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        if (js == null) return;
        PersistableBundle extras = new PersistableBundle();
        extras.putInt(IDLE, idle);
        try {
            js.schedule(new JobInfo.Builder(id, new ComponentName(ctx, HandOffJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(delay)
                    .setPersisted(true)
                    .setExtras(extras)
                    .build());
        } catch (Exception e) {
            // too many jobs: the next start of the app looks again
        }
    }

    /** A file arrived or failed: there is room for the next one. */
    public static class Finished extends BroadcastReceiver {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            kick(ctx.getApplicationContext());
        }
    }

    private volatile boolean stopped;

    @Override
    public boolean onStartJob(JobParameters params) {
        stopped = false;
        running = true;
        new Thread(() -> {
            Context ctx = getApplicationContext();
            try {
                boolean moved = false;
                try {
                    moved = run(ctx);
                } catch (Exception e) {
                    // next time
                }
                if (!stopped && OfflineStore.get(ctx).hasWaiting()) {
                    int idle = moved ? 0 : params.getExtras().getInt(IDLE) + 1;
                    schedule(ctx, params.getJobId() == JOB_A ? JOB_B : JOB_A, idle, HandOffRules.delayMs(idle));
                }
            } finally {
                running = false;
                jobFinished(params, false);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        return true; // Android took the time or the network away: it runs this one again
    }

    /** One look at every server with waiting titles; true when something moved on. */
    private boolean run(Context ctx) throws Exception {
        OfflineStore store = OfflineStore.get(ctx);
        boolean moved = false;
        Map<String, Api> apis = new HashMap<>();
        Map<String, JSONArray> jobs = new HashMap<>();
        Map<String, Boolean> full = new HashMap<>();
        for (JSONObject item : store.waiting()) {
            if (stopped) break;
            String server = item.getString("server");
            if (!apis.containsKey(server)) connect(ctx, store, server, item.optString("origin"), apis, jobs);
            Api api = apis.get(server);
            if (api == null) continue; // out of reach, or signed out
            int id = item.getInt("id");
            JSONObject job = byKey(jobs.get(server), item.optString("key"));
            boolean mine = OfflineRules.canSee(OfflineStore.ints(item.optJSONArray("profiles")), store.lastProfile(server));
            try {
                switch (HandOffRules.next(item.optString("quality"), job == null ? null : job.optString("status"),
                        job != null && !job.optString("file_url").isEmpty(), mine, store.running())) {
                    case START:
                        moved |= start(store, api, server, id, job.optString("file_url"));
                        break;
                    case ASK:
                        if (full.containsKey(server)) break;
                        JSONObject r = api.post("/api/items/" + id + "/download", new JSONObject().put("quality", item.optString("quality")));
                        if (!r.optString("url").isEmpty()) moved |= start(store, api, server, id, r.getString("url"));
                        else if (!r.optString("key").isEmpty()) moved |= store.asked(server, id, r.getString("key"));
                        break;
                    case FAIL:
                        store.fail(server, id, "server");
                        moved = true;
                        break;
                    default:
                }
            } catch (Api.HttpError e) {
                if (HandOffRules.refusedForGood(e.status)) store.fail(server, id, "HTTP " + e.status);
                else full.put(server, true); // 429: as many are being prepared as one user may have
            } catch (Exception e) {
                // this title next time; the others may still go
            }
        }
        return moved;
    }

    /** The address that answers: the one open last, or the one the download was asked on. Both must be the server's. */
    private static void connect(Context ctx, OfflineStore store, String server, String asked, Map<String, Api> apis, Map<String, JSONArray> jobs) {
        apis.put(server, null);
        for (String origin : new String[] {Prefs.origin(ctx), asked}) {
            if (origin == null || origin.isEmpty() || !server.equals(store.serverForPage(origin))) continue;
            Api api = Api.open(origin);
            if (api == null) continue;
            try {
                JSONArray list = api.get("/api/downloads").optJSONArray("jobs");
                apis.put(server, api);
                jobs.put(server, list == null ? new JSONArray() : list);
                return;
            } catch (Exception e) {
                // the other address, or next time
            }
        }
    }

    private static JSONObject byKey(JSONArray jobs, String key) {
        for (int i = 0; !key.isEmpty() && jobs != null && i < jobs.length(); i++) {
            JSONObject j = jobs.optJSONObject(i);
            if (j != null && key.equals(j.optString("key"))) return j;
        }
        return null;
    }

    private static boolean start(OfflineStore store, Api api, String server, int id, String url) throws Exception {
        String abs = OfflineRules.resolveOnPage(api.origin, url);
        if (abs == null) return false;
        store.start(server, id, abs, subtitles(api, id));
        return true;
    }

    /** The text subtitles, fetched with the session; without them rather than not at all. */
    private static JSONArray subtitles(Api api, int id) {
        JSONArray out = new JSONArray();
        try {
            JSONArray streams = api.get("/api/items/" + id).getJSONObject("item").optJSONArray("streams");
            for (int i = 0; streams != null && i < streams.length() && out.length() < MAX_SUBS; i++) {
                JSONObject st = streams.getJSONObject(i);
                if (!"subtitle".equals(st.optString("type")) || !st.optBoolean("text_based")) continue;
                String lang = st.optString("lang"), title = st.optString("title");
                try {
                    String text = api.text("/api/items/" + id + "/subtitles/" + st.optInt("type_index"));
                    String label = !title.isEmpty() ? title : lang.isEmpty() ? "" : new Locale(lang).getDisplayLanguage();
                    out.put(new JSONObject().put("lang", lang).put("label", label).put("text", text));
                } catch (Api.HttpError e) {
                    // this one can't be had
                }
            }
        } catch (Exception e) {
            return new JSONArray();
        }
        return out;
    }
}
