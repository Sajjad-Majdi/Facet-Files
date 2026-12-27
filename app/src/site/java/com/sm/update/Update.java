package com.sm.update;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A newer version from Sajjad Store. The public list is asked at most once a day; only version data travels, nothing about the user.
 * The user starts the download, and the system's own installer asks him again. The list is not signed: a file is offered to the installer
 * only when size, SHA-256, package name and signing certificate are right. Not for copies that come from an app store (they forbid it).
 */
public final class Update {
    public static final int NONE = 0, FOUND = 1, LOADING = 2, READY = 3, FAILED = 4;
    /** Why it failed: no net, no room on the phone, a file that is not ours (deleted). */
    public static final int NET = 1, ROOM = 2, WRONG = 3;
    /** The results of a look by hand. */
    public static final int NEWER = 1, LATEST = 0, SILENT = -1;
    public interface Watcher { void changed(); }
    public interface Answer { void is(int result); }

    /** The list stands on both copies of the store; the files only on the first. */
    private static final String[] STORE = {"https://sajjad-store.ource--ode.workers.dev", "https://sajjad-majdi.github.io/store"};
    private static Update one;

    private final Context c; private final String id; private final SharedPreferences kept; private final Handler main = new Handler(Looper.getMainLooper());
    private String[] store = STORE; private int state, fault; private Rules.Found found; private long got; private AtomicBoolean stop; private Thread job; private boolean asking, byHand; private final java.util.List<Answer> waiting = new java.util.ArrayList<>(); private final java.util.List<Watcher> watchers = new java.util.ArrayList<>();

    private Update(Context c, String id) {
        this.c = c.getApplicationContext(); this.id = id; kept = c.getSharedPreferences("update", 0);
        try { if (kept.contains("list")) found = Rules.pick(kept.getString("list", ""), id, version()); } catch (org.json.JSONException e) { /* asked again */ }
        state = found == null ? NONE : FOUND; if (found == null) { c.getSystemService(NotificationManager.class).cancel("update", 90); new Thread(() -> clean(null)).start(); }
    }
    /** id: the name of this app in the store. */
    public static Update of(Context c, String id) { if (one == null) one = new Update(c, id); return one; }
    /** Only for test builds: another address in place of the store. */
    public void practice(String address) { store = new String[] {address}; }

    public int state() { return state; }
    public int fault() { return fault; }
    public Rules.Found found() { return found; }
    public float part() { return found == null ? 0 : Math.min(1, got / (float) found.bytes); }
    public void watch(Watcher w) { if (!watchers.contains(w)) watchers.add(w); }
    public void leave(Watcher w) { watchers.remove(w); }
    /** Something the user should hear of now: newer, and not put off with "later". */
    public boolean notice() { return state != NONE && !found.version.equals(kept.getString("later", "")); }
    public void later() { if (found != null) kept.edit().putString("later", found.version).apply(); say(); }
    public boolean auto() { return kept.getBoolean("auto", true); }
    public void auto(boolean on) { kept.edit().putBoolean("auto", on).apply(); }
    public String page(String lang) { return STORE[0] + ("en".equals(lang) ? "/en/" : "/") + id + "/?have=" + version().replaceFirst("[^0-9.].*", ""); }
    public String version() { try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (PackageManager.NameNotFoundException e) { return "0"; } }
    private void say() { for (Watcher w : watchers.toArray(new Watcher[0])) w.changed(); }

    /** By itself (once a day, after the start) or by hand (always). */
    public void look(boolean hand, Answer end) {
        long now = System.currentTimeMillis(); if (state == LOADING || !hand && (!auto() || !Rules.due(kept.getLong("asked", 0), now))) { if (end != null) end.is(state == NONE ? SILENT : NEWER); return; }
        if (end != null) waiting.add(end); byHand |= hand; if (asking) return; asking = true; // a look by hand during the quiet one waits for the same answer
        Thread t = new Thread(() -> {
            String list = null; Rules.Found f = null;
            for (String s : store) try { String l = Load.text(s + "/apps.json", 400_000); f = Rules.pick(l, id, version()); list = l; break; } catch (Exception e) { /* the other address */ }
            String l = list; Rules.Found x = f;
            main.post(() -> {
                asking = false; boolean asked = byHand; byHand = false; Answer[] ends = waiting.toArray(new Answer[0]); waiting.clear();
                int result = SILENT;
                if (l != null) {
                    kept.edit().putLong("asked", now).putString("list", x == null ? "{\"apps\":[]}" : l).apply();
                    if (asked) kept.edit().remove("later").apply();
                    if (state == LOADING) result = NEWER; // the download that was started meanwhile is left alone
                    else {
                        boolean same = found != null && x != null && found.sha.equals(x.sha); if (!same || state == FAILED) { found = x; got = 0; state = x == null ? NONE : FOUND; } if (x == null) clean(null);
                        result = x == null ? LATEST : NEWER; say();
                    }
                }
                for (Answer e : ends) e.is(result);
            });
        }, "update-look"); t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); t.start();
    }

    /** One message per version, only where the app may show messages already. */
    public void tell(int icon, int color, String channel, String title, String text, Intent open) {
        NotificationManager m = c.getSystemService(NotificationManager.class); if (!notice() || found.version.equals(kept.getString("told", "")) || !m.areNotificationsEnabled()) return;
        kept.edit().putString("told", found.version).apply(); m.createNotificationChannel(new NotificationChannel("update", channel, NotificationManager.IMPORTANCE_LOW));
        m.notify("update", 90, new Notification.Builder(c, "update").setSmallIcon(icon).setColor(color).setContentTitle(title).setContentText(text).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(c, 90, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
    }

    private File dir() { return new File(c.getCacheDir(), "update"); }
    /** The checked file; its name is the only one that ApkFile hands out. */
    static File ready(Context c) { return new File(new File(c.getCacheDir(), "update"), "ready.apk"); }
    private void clean(File but) { File[] l = dir().listFiles(); if (l != null) for (File f : l) if (!f.equals(but)) f.delete(); }

    public void load() {
        if (found == null || state == LOADING || state == READY) return; Rules.Found f = found; AtomicBoolean halt = stop = new AtomicBoolean(); Thread before = job; state = LOADING; fault = 0; say();
        job = new Thread(() -> {
            int bad = 0; File part = new File(dir(), f.sha + ".part"), ready = ready(c);
            try {
                if (before != null) before.join(); // a stopped download may still hold the file
                dir().mkdirs(); if (ready.length() == f.bytes && Load.hash(ready).equals(f.sha)) ready.renameTo(part); // came before the app was closed
                clean(part); if (dir().getUsableSpace() + part.length() < f.bytes * 2 + 20_000_000) bad = ROOM;
                else { Load.file(store[0] + "/get/" + id, part, f.bytes, f.sha, n -> main.post(() -> { if (!halt.get() && state == LOADING) { got = n; say(); } }), halt::get); if (!halt.get()) { if (!ours(part)) { part.delete(); bad = WRONG; } else if (!part.renameTo(ready)) bad = ROOM; } }
            } catch (Load.Wrong e) { bad = WRONG; } catch (Exception e) { bad = dir().getUsableSpace() < 5_000_000 ? ROOM : NET; }
            int b = bad; main.post(() -> { if (halt.get()) return; state = b == 0 ? READY : FAILED; fault = b; say(); });
        }, "update-load"); job.setDaemon(true); job.start();
    }
    /** At once on the screen; what came stays, the next start goes on from there. */
    public void stop() { if (state != LOADING) return; stop.set(true); state = FOUND; say(); }

    /** The same app, newer, signed with the same certificate as the one that runs now. */
    private boolean ours(File f) {
        PackageManager p = c.getPackageManager();
        try {
            PackageInfo a = info(p, f.getPath(), true), b = info(p, c.getPackageName(), false);
            return a != null && c.getPackageName().equals(a.packageName) && code(a) > code(b) && same(signers(a), signers(b));
        } catch (PackageManager.NameNotFoundException | RuntimeException e) { return false; }
    }
    static boolean same(Set<String> a, Set<String> b) { return !a.isEmpty() && a.equals(b); }
    @SuppressWarnings("deprecation") private static long code(PackageInfo i) { return Build.VERSION.SDK_INT >= 28 ? i.getLongVersionCode() : i.versionCode; }
    @SuppressWarnings("deprecation") private static PackageInfo info(PackageManager p, String what, boolean file) throws PackageManager.NameNotFoundException {
        if (Build.VERSION.SDK_INT >= 28) { PackageInfo i = file ? p.getPackageArchiveInfo(what, PackageManager.GET_SIGNING_CERTIFICATES) : p.getPackageInfo(what, PackageManager.GET_SIGNING_CERTIFICATES); if (i == null || i.signingInfo != null) return i; }
        return file ? p.getPackageArchiveInfo(what, PackageManager.GET_SIGNATURES) : p.getPackageInfo(what, PackageManager.GET_SIGNATURES);
    }
    @SuppressWarnings("deprecation") private static Set<String> signers(PackageInfo i) {
        Signature[] l = Build.VERSION.SDK_INT >= 28 && i.signingInfo != null ? i.signingInfo.getApkContentsSigners() : i.signatures; Set<String> s = new HashSet<>(); if (l != null) for (Signature x : l) s.add(x.toCharsString()); return s;
    }

    /** Opens the system's installer; the user presses Install there. */
    public boolean install(Activity a) {
        if (state != READY || !ready(c).exists()) { if (state == READY) { state = FOUND; say(); } return false; }
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://" + c.getPackageName() + ".update/ready.apk"), "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { a.startActivity(i); return true; } catch (ActivityNotFoundException | SecurityException e) { return false; }
    }
}
