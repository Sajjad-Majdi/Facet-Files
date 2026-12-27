package com.sm.update;

import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** What counts as a newer version, and when the store is asked. No Android in here, so that it can be tested anywhere. */
public final class Rules {
    private static final Pattern VERSION = Pattern.compile("\\d{1,6}(\\.\\d{1,6}){0,4}"), SHA = Pattern.compile("[0-9a-f]{64}");
    static final long DAY = 24 * 3600_000L, MOST = 300_000_000;

    /** One entry of the store's list that is newer than the installed app. */
    public static final class Found {
        public final String version, sha, fa, en; public final long bytes;
        Found(String version, String sha, long bytes, String fa, String en) { this.version = version; this.sha = sha; this.bytes = bytes; this.fa = fa; this.en = en; }
    }
    private Rules() {}

    /** Number by number: 1.10 is newer than 1.9, and 1.2 is the same as 1.2.0. */
    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) { int d = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0, i < y.length ? Integer.parseInt(y[i]) : 0); if (d != 0) return d; }
        return 0;
    }
    /** Once a day; a clock that was set back does not silence it for long. */
    static boolean due(long last, long now) { return now - last >= DAY || now < last; }

    /** The app's entry in the list, or null: not there, not newer, or damaged. Throws when the list itself is not readable, so that the second address is asked. */
    static Found pick(String list, String id, String installed) throws JSONException {
        JSONArray apps = new JSONObject(list).getJSONArray("apps");
        for (int i = 0; i < apps.length(); i++) {
            JSONObject a = apps.optJSONObject(i); if (a == null || !id.equals(a.optString("id"))) continue;
            String v = a.optString("version"), sha = a.optString("sha256"); long bytes = a.optLong("bytes");
            if (!VERSION.matcher(v).matches() || !SHA.matcher(sha).matches() || bytes < 1000 || bytes > MOST) return null;
            String mine = installed.replaceFirst("[^0-9.].*", ""); if (!VERSION.matcher(mine).matches() || compare(v, mine) <= 0) return null;
            JSONObject news = a.optJSONObject("news"); return new Found(v, sha, bytes, two(news, "fa"), two(news, "en"));
        }
        return null;
    }
    /** At most two lines, none of them endless. */
    private static String two(JSONObject news, String lang) {
        JSONArray l = news == null ? null : news.optJSONArray(lang); StringBuilder b = new StringBuilder();
        for (int i = 0; l != null && i < Math.min(2, l.length()); i++) { String s = l.optString(i).replaceAll("\\s+", " ").trim(); if (!s.isEmpty()) b.append(b.length() == 0 ? "" : "\n").append(s.length() > 120 ? s.substring(0, 119) + "…" : s); }
        return b.toString();
    }
}
