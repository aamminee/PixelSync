package app.pixsync;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.provider.MediaStore;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Collection;

public class MainActivity extends Activity implements Server.Events {
    private static MediaStoreBridge bridge; // static so queued files survive screen rotation
    private Server server;
    private String code;
    private RingView ring;
    private TextView status, detail, saved, sendButton;
    private LinearLayout recent, codeCard;
    private int bg, card, text, muted, accent, track, ok;
    private int done, total;
    private float dp;
    private boolean dark;
    private final List<GradientDrawable> glass = new ArrayList<GradientDrawable>();
    private List<Uri> pendingDelete;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        bg = dark ? 0xFF0E1013 : 0xFFF5F6F8;
        card = dark ? 0xFF1A1D22 : 0xFFFFFFFF;
        text = dark ? 0xFFF2F3F5 : 0xFF14161A;
        muted = dark ? 0xFF9AA0AA : 0xFF687080;
        accent = dark ? 0xFF8E8CFF : 0xFF5355E8;
        track = dark ? 0xFF262A31 : 0xFFE4E7ED;
        ok = dark ? 0xFF4FD18B : 0xFF15935A;
        dp = getResources().getDisplayMetrics().density;
        if (bridge == null) bridge = new MediaStoreBridge(this);
        SharedPreferences p = getSharedPreferences("app", 0);
        code = p.getString("code", null);
        if (code == null) {
            code = Crypto.newCode();
            p.edit().putString("code", code).apply();
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        if (!dark) getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | 0x10 /* light nav bar, API 26 */);
        build();
        if (b == null) takeShared(getIntent());
    }

    private void build() {
        ScrollView scroll = new ScrollView(this);
        glass.clear();
        scroll.setFillViewport(true);
        LinearLayout root = column();
        root.setPadding(px(22), px(28), px(22), px(28));
        scroll.addView(root);

        root.addView(label("PixSync", 32, text, true));

        LinearLayout hero = card(root);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF3B61F0, 0xFF8C4DEB});
        g.setCornerRadius(32 * dp);
        hero.setBackground(g);
        hero.setElevation(8 * dp);
        ring = new RingView(this);
        ring.track = 0x38FFFFFF;
        ring.accent = 0xFFFFFFFF;
        ring.ok = 0xFFFFFFFF;
        ring.text = 0xFFFFFFFF;
        ring.muted = 0xCCFFFFFF;
        hero.addView(ring, new LinearLayout.LayoutParams(-1, px(220)));
        status = label("Starting…", 19, 0xFFFFFFFF, true);
        status.setGravity(Gravity.CENTER);
        hero.addView(status);
        detail = label("", 14, 0xCCFFFFFF, false);
        detail.setGravity(Gravity.CENTER);
        hero.addView(detail);

        codeCard = card(root);
        codeCard.addView(label("PAIRING CODE", 12, muted, true));
        TextView c = label(code, 30, text, false);
        c.setTypeface(Typeface.MONOSPACE);
        c.setTextIsSelectable(true);
        codeCard.addView(c);
        codeCard.addView(label("Type it once on your iPhone.", 13, muted, false));

        LinearLayout library = card(root);
        saved = label("", 16, text, true);
        library.addView(saved);
        recent = column();
        library.addView(recent);

        sendButton = button("Send to iPhone", accent, 0xFFFFFFFF, root);
        sendButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendMenu(); }
        });
        button("Turn on backup in Google Photos", glassColor(), text, root).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { photosHelp(); }
        });
        button("Receive everything again", 0, muted, root).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Receive everything again?")
                        .setMessage("The next sync will copy your whole iPhone library, including files you already have here. You may get duplicates.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Reset", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                bridge.forget();
                                refresh();
                            }
                        }).show();
            }
        });
        LinearLayout look = column();
        look.setPadding(px(22), px(28), px(22), px(28));
        look.addView(label("Appearance", 32, text, true));
        LinearLayout slide = card(look);
        slide.addView(label("Glass", 17, text, true));
        slide.addView(label("Clear  ←→  Solid", 13, muted, false));
        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(getSharedPreferences("app", 0).getInt("solidity", 25));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                getSharedPreferences("app", 0).edit().putInt("solidity", p).apply();
                for (GradientDrawable g : glass) g.setColor(glassColor());
            }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        slide.addView(bar);
        card(look).addView(label("Every card in the app follows this slider.", 14, muted, false));

        final ScrollView lookScroll = new ScrollView(this);
        lookScroll.addView(look);
        lookScroll.setVisibility(View.GONE);
        final ScrollView main = scroll;
        FrameLayout pages = new FrameLayout(this);
        pages.addView(main);
        pages.addView(lookScroll);

        LinearLayout page = column();
        page.setBackground(new Backdrop());
        page.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout tabs = new LinearLayout(this);
        tabs.setPadding(px(6), px(6), px(6), px(6));
        tabs.setBackground(glassShape(30));
        final TextView sync = tab("Sync", tabs), appearance = tab("Appearance", tabs);
        View.OnClickListener pick = new View.OnClickListener() {
            public void onClick(View v) {
                boolean first = v == sync;
                main.setVisibility(first ? View.VISIBLE : View.GONE);
                lookScroll.setVisibility(first ? View.GONE : View.VISIBLE);
                sync.setTextColor(first ? accent : muted);
                appearance.setTextColor(first ? muted : accent);
            }
        };
        sync.setOnClickListener(pick);
        appearance.setOnClickListener(pick);
        sync.setTextColor(accent);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(px(22), px(6), px(22), px(14));
        page.addView(tabs, lp);
        setContentView(page);
        refresh();
    }

    private void sendMenu() {
        String[] items = bridge.queueSize() == 0
                ? new String[]{"Choose by folder, type or date", "Pick photos and videos"}
                : new String[]{"Choose by folder, type or date", "Pick photos and videos", "Cancel the waiting files"};
        new AlertDialog.Builder(this).setTitle("Send to iPhone").setItems(items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int which) {
                if (which == 0) chooseByFilter();
                else if (which == 1) pickFiles();
                else {
                    bridge.clearQueue();
                    refresh();
                }
            }
        }).show();
    }

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, 1);
    }

    private void chooseByFilter() {
        String[] need = Build.VERSION.SDK_INT >= 33
                ? new String[]{"android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO"}
                : new String[]{"android.permission.READ_EXTERNAL_STORAGE"};
        for (String p : need) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(need, 2);
                return;
            }
        }
        new FilterDialog(this, bridge.library(), new FilterDialog.Done() {
            public void chosen(List<Uri> uris) {
                for (Uri u : uris) bridge.enqueue(u);
                refresh();
            }
        }).show();
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] results) {
        if (req != 2 || results.length == 0) return;
        for (int r : results) {
            if (r != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Allow photo access in Settings to choose by folder", Toast.LENGTH_LONG).show();
                return;
            }
        }
        chooseByFilter();
    }

    private void photosHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Back up every folder")
                .setMessage("Google Photos only backs up the camera folder on its own.\n\nIn Google Photos, tap your profile picture → Photos settings → Backup → Back up device folders, then switch on Screenshots, ScreenRecordings, Downloads, WhatsApp and any other folder you want. New folders appear there after their first sync.")
                .setNegativeButton("Close", null)
                .setPositiveButton("Open Photos", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Intent i = getPackageManager().getLaunchIntentForPackage("com.google.android.apps.photos");
                        if (i != null) startActivity(i);
                        else Toast.makeText(MainActivity.this, "Google Photos isn't installed", Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    private int px(int v) { return (int) (v * dp); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView label(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(0, px(3), 0, px(3));
        return t;
    }

    private GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(20 * dp);
        return g;
    }

    private int glassColor() {
        int solidity = getSharedPreferences("app", 0).getInt("solidity", 25);
        return ((0x40 + solidity * 0xBF / 100) << 24) | (card & 0x00FFFFFF);
    }

    /** A see-through panel with a thin bright edge. */
    private GradientDrawable glassShape(int radius) {
        GradientDrawable g = round(glassColor());
        g.setCornerRadius(radius * dp);
        g.setStroke(px(1), dark ? 0x33FFFFFF : 0xCCFFFFFF);
        glass.add(g);
        return g;
    }

    private TextView tab(String name, LinearLayout bar) {
        TextView t = label(name, 15, muted, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, px(12), 0, px(12));
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        return t;
    }

    /** Soft colour blobs for the glass to sit on. */
    private final class Backdrop extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            c.drawColor(bg);
            blob(c, 0, h * 0.08f, w * 0.9f, 0x884A74FF);
            blob(c, w, h * 0.45f, w * 0.85f, 0x779B55F0);
            blob(c, w * 0.1f, h * 0.9f, w * 0.8f, 0x6630C5C0);
        }

        private void blob(Canvas c, float x, float y, float r, int color) {
            paint.setShader(new RadialGradient(x, y, r, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, paint);
        }

        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout l = column();
        l.setBackground(glassShape(26));
        l.setPadding(px(20), px(16), px(20), px(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(18);
        parent.addView(l, lp);
        return l;
    }

    private TextView button(String s, int fill, int color, LinearLayout parent) {
        TextView t = label(s, 16, color, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(16), px(16), px(16), px(16));
        t.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33888888), round(fill), null));
        t.setClickable(true);
        t.setFocusable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = px(12);
        parent.addView(t, lp);
        return t;
    }

    private void refresh() {
        int n = bridge.total();
        saved.setText(n == 0 ? "Nothing received yet" : n + " items received");
        int q = bridge.queueSize();
        sendButton.setText(q == 0 ? "Send to iPhone" : q + " waiting to send · add more");
    }

    private void takeShared(Intent i) {
        if (i == null) return;
        ArrayList<Uri> uris = new ArrayList<Uri>();
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            ArrayList<Uri> list = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) uris.addAll(list);
        }
        for (Uri u : uris) bridge.enqueue(u);
        if (!uris.isEmpty()) refresh();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        takeShared(i);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 3) {
            if (res == RESULT_OK && pendingDelete != null)
                Toast.makeText(this, "Deleted " + pendingDelete.size(), Toast.LENGTH_SHORT).show();
            pendingDelete = null;
            return;
        }
        if (req != 1 || res != RESULT_OK || data == null) return;
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) bridge.enqueue(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            bridge.enqueue(data.getData());
        }
        refresh();
    }

    @Override protected void onStart() {
        super.onStart();
        server = new Server(this, code, bridge, this);
        server.start();
    }

    @Override protected void onStop() {
        super.onStop();
        if (server != null) server.stop();
        server = null;
    }

    private void ui(Runnable r) { runOnUiThread(r); }

    public void waiting() {
        ui(new Runnable() { public void run() {
            ring.set(RingView.WAITING, 0, 0);
            status.setText("Waiting for your iPhone");
            detail.setText("Open PixSync on it, on the same Wi-Fi.");
            codeCard.setVisibility(View.VISIBLE);
        }});
    }

    public void problem(final String t) {
        ui(new Runnable() { public void run() {
            status.setText(t);
            detail.setText("");
            codeCard.setVisibility(View.VISIBLE);
        }});
    }

    public void connected(final String device) {
        ui(new Runnable() { public void run() {
            done = 0;
            total = 0;
            status.setText("Connected to " + device);
            detail.setText("Checking for new files…");
            codeCard.setVisibility(View.GONE);
        }});
    }

    public void plan(final int n) {
        ui(new Runnable() { public void run() {
            done = 0;
            total = n;
            ring.set(RingView.SYNCING, 0, n);
            status.setText("Syncing");
        }});
    }

    public void received(final String name, final String folder) {
        ui(new Runnable() { public void run() {
            done++;
            ring.set(RingView.SYNCING, done, Math.max(total, done));
            detail.setText(name);
            TextView t = label(name + "\n" + folder, 13, muted, false);
            recent.addView(t, 0);
            while (recent.getChildCount() > 4) recent.removeViewAt(4);
            refresh();
        }});
    }

    public void ready(final int fresh) {
        ui(new Runnable() { public void run() {
            ring.set(RingView.DONE, 0, 0);
            status.setText(fresh == 0 ? "All synced" : fresh + " new on your iPhone");
            detail.setText(fresh == 0 ? "Nothing left to send." : "Sending is controlled from the iPhone.");
        }});
    }

    public void sentBack(final String name) {
        ui(new Runnable() { public void run() {
            detail.setText("Sent " + name + " to iPhone");
            refresh();
        }});
    }

    public void sentBatch(final List<Session.Outgoing> items) {
        ui(new Runnable() { public void run() {
            if (!isFinishing()) offerDelete(items);
        }});
    }

    private void offerDelete(List<Session.Outgoing> items) {
        final List<Uri> uris = new ArrayList<Uri>();
        List<String> names = new ArrayList<String>();
        for (Session.Outgoing o : items) {
            Uri u = mediaUri((Uri) o.source);
            if (u != null) {
                uris.add(u);
                names.add(o.name);
            }
        }
        if (uris.isEmpty()) return;
        final boolean[] picked = new boolean[uris.size()];
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Sent " + uris.size() + ". Delete any from this Pixel?")
                .setMultiChoiceItems(names.toArray(new String[0]), picked, new DialogInterface.OnMultiChoiceClickListener() {
                    public void onClick(DialogInterface d, int i, boolean on) { picked[i] = on; }
                })
                .setNegativeButton("Keep all", null)
                .setNeutralButton("Select all", null)
                .setPositiveButton("Delete selected", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        List<Uri> chosen = new ArrayList<Uri>();
                        for (int i = 0; i < picked.length; i++) if (picked[i]) chosen.add(uris.get(i));
                        if (!chosen.isEmpty()) delete(chosen);
                    }
                }).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                for (int i = 0; i < picked.length; i++) {
                    picked[i] = true;
                    dialog.getListView().setItemChecked(i, true);
                }
            }
        });
    }

    /** Files chosen with the system picker have a different address from the library's own. */
    private Uri mediaUri(Uri u) {
        if ("media".equals(u.getAuthority())) return u.toString().contains("/picker") ? null : u;
        try {
            return (Uri) MediaStore.class.getMethod("getMediaUri", Context.class, Uri.class).invoke(null, this, u);
        } catch (Exception e) {
            return null; // not something we can delete
        }
    }

    private void delete(List<Uri> uris) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                pendingDelete = uris;
                PendingIntent p = (PendingIntent) MediaStore.class
                        .getMethod("createDeleteRequest", ContentResolver.class, Collection.class)
                        .invoke(null, getContentResolver(), uris);
                startIntentSenderForResult(p.getIntentSender(), 3, null, 0, 0, 0);
            } else {
                for (Uri u : uris) getContentResolver().delete(u, null, null);
            }
        } catch (Exception e) {
            Toast.makeText(this, "Android didn't allow deleting these", Toast.LENGTH_LONG).show();
        }
    }

    public void idle() {
        ui(new Runnable() { public void run() {
            ring.set(RingView.DONE, done, total);
            status.setText("Sync finished");
            detail.setText("Items you filtered out stay on the iPhone.");
            refresh();
        }});
    }
}
