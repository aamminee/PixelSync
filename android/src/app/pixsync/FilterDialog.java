package app.pixsync;

import android.app.*;
import android.content.Context;
import android.content.DialogInterface;
import android.net.Uri;
import android.view.View;
import android.widget.*;
import java.util.*;

/** Pick what goes back to the iPhone by type, date and folder, with a live count. */
final class FilterDialog {
    interface Done { void chosen(List<Uri> uris); }

    private static final long[] DAYS = {0, 1, 7, 30, 91, 182, 365};
    private static final int CUSTOM = 7;
    private final Activity ctx;
    private final List<MediaStoreBridge.Local> all;
    private final Done done;
    private final Set<String> folders = new HashSet<String>();
    private CheckBox photos, videos;
    private Spinner when;
    private Button from, to;
    private TextView count;
    private long fromMs, toMs;

    FilterDialog(Activity ctx, List<MediaStoreBridge.Local> all, Done done) {
        this.ctx = ctx;
        this.all = all;
        this.done = done;
        toMs = System.currentTimeMillis();
        fromMs = toMs - 30L * 86400000;
    }

    void show() {
        float d = ctx.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding((int) (22 * d), (int) (10 * d), (int) (22 * d), (int) (10 * d));

        count = new TextView(ctx);
        count.setTextSize(18);
        root.addView(count);
        photos = check(root, "Photos");
        videos = check(root, "Videos");

        when = new Spinner(ctx);
        when.setAdapter(new ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Any time", "Last day", "Last week", "Last month", "Last 3 months", "Last 6 months", "Last year", "Custom dates"}));
        root.addView(when);
        from = dateButton(root, true);
        to = dateButton(root, false);
        when.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                from.setVisibility(pos == CUSTOM ? View.VISIBLE : View.GONE);
                to.setVisibility(pos == CUSTOM ? View.VISIBLE : View.GONE);
                update();
            }
            public void onNothingSelected(AdapterView<?> p) { }
        });

        final TreeMap<String, Integer> names = new TreeMap<String, Integer>();
        for (MediaStoreBridge.Local l : all)
            names.put(l.folder, names.containsKey(l.folder) ? names.get(l.folder) + 1 : 1);
        // Nothing is ticked at first, so a whole library is never sent by accident.
        for (final Map.Entry<String, Integer> e : names.entrySet()) {
            CheckBox box = new CheckBox(ctx);
            box.setText(e.getKey() + "  (" + e.getValue() + ")");
            box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                public void onCheckedChanged(CompoundButton b, boolean on) {
                    if (on) folders.add(e.getKey());
                    else folders.remove(e.getKey());
                    update();
                }
            });
            root.addView(box);
        }

        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(root);
        new AlertDialog.Builder(ctx).setTitle("Choose folders").setView(scroll)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Add to send", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int w) { done.chosen(matches()); }
                }).show();
        update();
    }

    private CheckBox check(LinearLayout root, String text) {
        CheckBox box = new CheckBox(ctx);
        box.setText(text);
        box.setChecked(true);
        box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton b, boolean on) { update(); }
        });
        root.addView(box);
        return box;
    }

    private Button dateButton(LinearLayout root, final boolean start) {
        final Button b = new Button(ctx);
        b.setAllCaps(false);
        label(b, start);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Calendar c = Calendar.getInstance();
                c.setTimeInMillis(start ? fromMs : toMs);
                new DatePickerDialog(ctx, new DatePickerDialog.OnDateSetListener() {
                    public void onDateSet(DatePicker p, int y, int m, int day) {
                        Calendar picked = Calendar.getInstance();
                        picked.clear();
                        picked.set(y, m, day, start ? 0 : 23, start ? 0 : 59, start ? 0 : 59);
                        if (start) fromMs = picked.getTimeInMillis();
                        else toMs = picked.getTimeInMillis();
                        label(b, start);
                        update();
                    }
                }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
            }
        });
        root.addView(b);
        return b;
    }

    private void label(Button b, boolean start) {
        b.setText((start ? "From " : "To ") + java.text.DateFormat.getDateInstance().format(new Date(start ? fromMs : toMs)));
    }

    private List<Uri> matches() {
        List<Uri> out = new ArrayList<Uri>();
        long now = System.currentTimeMillis();
        int mode = when.getSelectedItemPosition();
        for (MediaStoreBridge.Local l : all) {
            if (l.video ? !videos.isChecked() : !photos.isChecked()) continue;
            if (!folders.contains(l.folder)) continue;
            if (mode == CUSTOM && (l.taken < fromMs || l.taken > toMs)) continue;
            if (mode > 0 && mode < CUSTOM && l.taken < now - DAYS[mode] * 86400000L) continue;
            out.add(l.uri);
        }
        return out;
    }

    private void update() {
        if (count != null && videos != null && when != null) count.setText(matches().size() + " items selected");
    }
}
