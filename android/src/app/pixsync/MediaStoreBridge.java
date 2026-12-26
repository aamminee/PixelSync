package app.pixsync;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.*;

/** Saves incoming files into the right media folders, and reads files queued for the iPhone. */
final class MediaStoreBridge implements Session.Store {
    private final Context ctx;
    private final SharedPreferences seen, sentBefore;
    private final List<Session.Outgoing> queue = Collections.synchronizedList(new ArrayList<Session.Outgoing>());

    MediaStoreBridge(Context c) {
        ctx = c.getApplicationContext();
        seen = ctx.getSharedPreferences("received", 0);
        sentBefore = ctx.getSharedPreferences("sent", 0);
    }

    public boolean has(String id) { return seen.contains(id); }

    public boolean present(String id) {
        Object saved = seen.getAll().get(id);
        if (!(saved instanceof String)) return false;
        try {
            Cursor c = ctx.getContentResolver().query(Uri.parse((String) saved), new String[]{"_id"}, null, null, null);
            if (c == null) return false;
            try {
                return c.moveToFirst();
            } finally {
                c.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    void forget() { seen.edit().clear().apply(); }

    int total() { return seen.getAll().size(); }

    int queueSize() { return queue.size(); }

    public Session.Sink create(final String id, String name, final String folder, boolean video, final long taken) throws IOException {
        final ContentResolver cr = ctx.getContentResolver();
        ContentValues v = new ContentValues();
        v.put("_display_name", name);
        v.put("mime_type", mime(name, video));
        v.put("relative_path", folder + "/");
        v.put("is_pending", 1);
        if (taken > 0) v.put("datetaken", taken);
        Uri base = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        final Uri uri;
        final OutputStream out;
        try {
            uri = cr.insert(base, v);
            if (uri == null) throw new IOException("Android refused the file");
        } catch (RuntimeException e) {
            throw new IOException(e.getMessage());
        }
        try {
            out = cr.openOutputStream(uri);
        } catch (Exception e) {
            cr.delete(uri, null, null);
            throw new IOException(e.getMessage());
        }
        return new Session.Sink() {
            public OutputStream stream() { return out; }

            public void commit() throws IOException {
                out.close();
                ContentValues done = new ContentValues();
                done.put("is_pending", 0);
                if (taken > 0) done.put("datetaken", taken);
                cr.update(uri, done, null, null);
                keepDate(uri, taken);
                seen.edit().putString(id, uri.toString()).apply();
            }

            public void abort() {
                try { out.close(); } catch (IOException ignored) { }
                cr.delete(uri, null, null);
            }
        };
    }

    /** Keeps the original date on files that carry no date of their own (screenshots, downloads). */
    private void keepDate(Uri uri, long taken) {
        if (taken <= 0) return;
        try {
            Cursor c = ctx.getContentResolver().query(uri, new String[]{"_data"}, null, null, null);
            if (c == null) return;
            try {
                if (c.moveToFirst() && c.getString(0) != null) new File(c.getString(0)).setLastModified(taken);
            } finally {
                c.close();
            }
        } catch (Exception ignored) { }
    }

    static String mime(String name, boolean video) {
        String e = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (video) {
            if (e.equals("mov")) return "video/quicktime";
            if (e.equals("3gp")) return "video/3gpp";
            return "video/mp4";
        }
        if (e.equals("heic") || e.equals("heif")) return "image/heic";
        if (e.equals("png")) return "image/png";
        if (e.equals("gif")) return "image/gif";
        if (e.equals("webp")) return "image/webp";
        if (e.equals("dng")) return "image/x-adobe-dng";
        return "image/jpeg";
    }

    void enqueue(Uri uri) {
        ContentResolver cr = ctx.getContentResolver();
        Session.Outgoing o = new Session.Outgoing();
        o.id = UUID.randomUUID().toString();
        o.source = uri;
        String type = cr.getType(uri);
        o.kind = type != null && type.startsWith("video") ? "video" : "image";
        o.name = o.kind.equals("video") ? "video.mp4" : "photo.jpg";
        try {
            Cursor c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst() && c.getString(0) != null) o.name = c.getString(0);
                } finally {
                    c.close();
                }
            }
        } catch (Exception ignored) { }
        queue.add(o);
    }

    public List<Session.Outgoing> queued() {
        synchronized (queue) { return new ArrayList<Session.Outgoing>(queue); }
    }

    public InputStream open(Session.Outgoing o) throws IOException {
        InputStream in = ctx.getContentResolver().openInputStream((Uri) o.source);
        if (in == null) throw new IOException("Missing");
        return in;
    }

    public void sent(Session.Outgoing o) {
        queue.remove(o);
        sentBefore.edit().putBoolean(o.source.toString(), true).apply();
    }

    void clearQueue() { queue.clear(); }

    /** One photo or video on this phone. */
    static final class Local {
        Uri uri;
        String folder;
        boolean video;
        long taken;
    }

    /** Everything on the Pixel, leaving out what came from the iPhone or was already sent to it. */
    List<Local> library() {
        Set<String> skip = new HashSet<String>(sentBefore.getAll().keySet());
        for (Object v : seen.getAll().values()) if (v instanceof String) skip.add((String) v);
        List<Local> out = new ArrayList<Local>();
        for (int k = 0; k < 2; k++) {
            boolean video = k == 1;
            Uri base = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            Cursor c = ctx.getContentResolver().query(base,
                    new String[]{"_id", "bucket_display_name", "datetaken", "date_added"}, null, null, null);
            if (c == null) continue;
            try {
                while (c.moveToNext()) {
                    Local l = new Local();
                    l.uri = ContentUris.withAppendedId(base, c.getLong(0));
                    if (skip.contains(l.uri.toString())) continue;
                    l.folder = c.getString(1) == null ? "Other" : c.getString(1);
                    l.taken = c.getLong(2) > 0 ? c.getLong(2) : c.getLong(3) * 1000;
                    l.video = video;
                    out.add(l);
                }
            } finally {
                c.close();
            }
        }
        return out;
    }
}
