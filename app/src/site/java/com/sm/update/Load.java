package com.sm.update;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/** Small texts and one big file over HTTP. The file goes on where it stopped, and is good only with the expected size and SHA-256. */
final class Load {
    /** The file came, but it is not the one that was promised. */
    static final class Wrong extends IOException { Wrong(String s) { super(s); } }
    private Load() {}

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection(); c.setConnectTimeout(12000); c.setReadTimeout(20000); c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "SmUpdate/1"); c.setRequestProperty("Accept-Encoding", "identity"); return c;
    }
    static String text(String url, int most) throws IOException {
        HttpURLConnection c = open(url);
        try {
            if (c.getResponseCode() != 200) throw new IOException("answer " + c.getResponseCode());
            byte[] b = new byte[most + 1]; int n = 0; long end = System.nanoTime() + 60_000_000_000L; // an answer that only trickles is given up
            try (InputStream in = c.getInputStream()) { for (int k; n < b.length && (k = in.read(b, n, b.length - n)) > 0; ) { n += k; if (System.nanoTime() > end) throw new IOException("too slow"); } }
            if (n > most) throw new IOException("too long"); return new String(b, 0, n, java.nio.charset.StandardCharsets.UTF_8);
        } finally { c.disconnect(); }
    }
    /** Fills the file up to its size. Ends quietly when stopped; what is there stays for the next time. A wrong file is deleted. */
    static void file(String url, File to, long bytes, String sha, LongConsumer got, BooleanSupplier stop) throws IOException {
        if (to.length() > bytes) to.delete();
        for (int fails = 0; to.length() < bytes; ) {
            if (stop.getAsBoolean()) return; long before = to.length();
            try { piece(url, to, bytes, sha, got, stop); if (!stop.getAsBoolean() && to.length() < bytes) throw new IOException("ended early"); }
            catch (Wrong e) { to.delete(); throw e; }
            catch (IOException e) {
                if (stop.getAsBoolean()) return; fails = to.length() > before ? 1 : fails + 1; if (fails > 3) throw e;
                try { Thread.sleep(600L * fails); } catch (InterruptedException x) { throw e; }
            }
        }
        if (!stop.getAsBoolean() && !hash(to).equals(sha)) { to.delete(); throw new Wrong("sha"); }
    }
    private static void piece(String url, File to, long bytes, String sha, LongConsumer got, BooleanSupplier stop) throws IOException {
        long have = to.length(); HttpURLConnection c = open(url);
        try (RandomAccessFile f = new RandomAccessFile(to, "rw")) {
            if (have > 0) { c.setRequestProperty("Range", "bytes=" + have + "-"); c.setRequestProperty("If-Range", '"' + sha + '"'); }
            int code = c.getResponseCode(); if (code != 200 && code != 206) throw new IOException("answer " + code);
            String range = c.getHeaderField("Content-Range"); if (code == 206 && (range == null || !range.startsWith("bytes " + have + "-"))) throw new IOException("other piece");
            if (code == 200) { have = 0; f.setLength(0); } f.seek(have); long told = 0; got.accept(have);
            try (InputStream in = c.getInputStream()) {
                byte[] b = new byte[32768];
                for (int n; (n = in.read(b)) > 0; ) {
                    if (stop.getAsBoolean()) return; if (have + n > bytes) throw new Wrong("too big"); f.write(b, 0, n); have += n;
                    long now = System.nanoTime(); if (now - told > 60_000_000L || have == bytes) { told = now; got.accept(have); }
                }
            }
        } finally { c.disconnect(); }
    }
    static String hash(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256"); byte[] b = new byte[65536]; for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
            StringBuilder s = new StringBuilder(); for (byte x : d.digest()) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16)); return s.toString();
        } catch (NoSuchAlgorithmException e) { throw new IOException(e); }
    }
}
