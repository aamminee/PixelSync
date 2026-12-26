package app.pixsync;

import java.io.*;
import java.util.*;
import org.json.*;

/** One connection from the iPhone. Pure Java so it can be tested off-device. */
final class Session {
    interface Sink {
        OutputStream stream();
        void commit() throws IOException;
        void abort();
    }
    static final class Outgoing {
        String id, name, kind;
        long size;
        Object source;
    }
    interface Store {
        boolean has(String id);
        boolean present(String id); // still on this phone
        Sink create(String id, String name, String folder, boolean video, long taken) throws IOException;
        List<Outgoing> queued();
        InputStream open(Outgoing o) throws IOException;
        void sent(Outgoing o);
    }
    interface Listener {
        void connected(String device);
        void plan(int total);
        void ready(int fresh);
        void received(String name, String folder);
        void sentBack(String name);
        void idle();
        void sentBatch(List<Outgoing> items);
    }

    private final Crypto.Channel ch;
    private final Store store;
    private final Listener ui;

    Session(Crypto.Channel ch, Store store, Listener ui) {
        this.ch = ch;
        this.store = store;
        this.ui = ui;
    }

    private JSONObject readJson() throws Exception {
        byte[] f = ch.read();
        if (f[0] != 0) throw new IOException("Expected a message");
        return new JSONObject(new String(f, 1, f.length - 1, "UTF-8"));
    }

    private void send(JSONObject o) throws Exception {
        byte[] b = o.toString().getBytes("UTF-8");
        ch.write(0, b, b.length);
        ch.flush();
    }

    private static JSONObject msg(String type) throws JSONException {
        return new JSONObject().put("type", type);
    }

    void run() throws Exception {
        JSONObject hello = readJson(); // fails here if the pairing code is wrong
        send(msg("hello").put("name", "Pixel"));
        ui.connected(hello.optString("name", "iPhone"));
        while (true) {
            JSONObject m = readJson();
            String type = m.getString("type");
            if (type.equals("plan")) {
                ui.plan(m.getInt("total"));
            } else if (type.equals("have")) {
                JSONArray ids = m.getJSONArray("ids"), need = new JSONArray();
                for (int i = 0; i < ids.length(); i++)
                    if (!store.has(ids.getString(i))) need.put(ids.getString(i));
                send(msg("need").put("ids", need));
            } else if (type.equals("file")) {
                receive(m);
            } else if (type.equals("verify")) {
                JSONArray ids = m.getJSONArray("ids"), here = new JSONArray();
                for (int i = 0; i < ids.length(); i++)
                    if (store.present(ids.getString(i))) here.put(ids.getString(i));
                send(msg("present").put("ids", here));
            } else if (type.equals("peek")) {
                send(msg("waiting").put("count", store.queued().size()));
            } else if (type.equals("ready")) {
                ui.ready(m.getInt("new"));
            } else if (type.equals("pull")) {
                pushQueued();
            } else if (type.equals("idle")) {
                ui.idle();
            } else {
                throw new IOException("Unknown message " + type);
            }
        }
    }

    private void receive(JSONObject m) throws Exception {
        String id = m.getString("id");
        String name = cleanName(m.getString("name"));
        boolean video = "video".equals(m.getString("kind"));
        String folder = cleanFolder(m.getString("folder"), video);
        long size = m.getLong("size"), got = 0;
        Sink sink = null;
        String error = null;
        try {
            sink = store.create(id, name, folder, video, m.optLong("taken", 0));
        } catch (Exception e) {
            error = String.valueOf(e.getMessage());
        }
        boolean done = false;
        long motion = m.optLong("motion", 0);
        boolean first = true;
        try {
            while (true) {
                byte[] f = ch.read();
                if (f[0] == 1) {
                    got += f.length - 1;
                    if (error == null) {
                        try {
                            if (first && motion > 0)
                                MotionPhoto.writeHead(sink.stream(), f, 1, f.length - 1, motion, m.optString("motionMime", "video/mp4"));
                            else
                                sink.stream().write(f, 1, f.length - 1);
                            first = false;
                        } catch (IOException e) {
                            error = String.valueOf(e.getMessage());
                        }
                    }
                } else {
                    JSONObject end = new JSONObject(new String(f, 1, f.length - 1, "UTF-8"));
                    if (!"end".equals(end.optString("type"))) throw new IOException("Transfer broke");
                    break;
                }
            }
            if (error == null && got != size) error = "Size mismatch";
            if (error == null) {
                try {
                    sink.commit();
                    done = true;
                } catch (Exception e) {
                    error = String.valueOf(e.getMessage());
                }
            }
        } finally {
            if (!done && sink != null) sink.abort();
        }
        if (done) {
            ui.received(name, folder);
            send(msg("ok").put("id", id));
        } else {
            send(msg("fail").put("id", id).put("error", error));
        }
    }

    private void pushQueued() throws Exception {
        List<Outgoing> delivered = new ArrayList<Outgoing>();
        for (Outgoing o : store.queued()) {
            InputStream in;
            try {
                in = store.open(o);
            } catch (Exception e) {
                store.sent(o); // file vanished, drop it from the queue
                continue;
            }
            try {
                send(msg("file").put("id", o.id).put("name", o.name).put("kind", o.kind));
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) ch.write(1, buf, n);
                send(msg("end"));
            } finally {
                in.close();
            }
            if ("ok".equals(readJson().getString("type"))) {
                store.sent(o);
                ui.sentBack(o.name);
                delivered.add(o);
            }
        }
        send(msg("done"));
        if (!delivered.isEmpty()) ui.sentBatch(delivered);
    }

    static String cleanPart(String s) {
        s = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (s.startsWith(".")) s = s.substring(1);
        if (s.length() > 100) s = s.substring(s.length() - 100);
        return s;
    }

    static String cleanName(String s) {
        String c = cleanPart(s);
        return c.isEmpty() ? "file" : c;
    }

    /** Android only allows media in certain top folders; anything else goes to Downloads. */
    static String cleanFolder(String f, boolean video) {
        String[] parts = f.split("/");
        String root = parts[0];
        boolean ok = root.equals("DCIM") || root.equals("Pictures") || (video && root.equals("Movies"));
        StringBuilder out = new StringBuilder(root);
        for (int i = 1; i < parts.length; i++) {
            String p = cleanPart(parts[i]);
            if (!p.isEmpty()) out.append('/').append(p);
        }
        return ok ? out.toString() : "Pictures/Downloads";
    }
}
