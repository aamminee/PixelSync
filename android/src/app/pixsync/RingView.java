package app.pixsync;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** The big status ring: spins while waiting, fills while syncing, ticks when done. */
final class RingView extends View {
    static final int WAITING = 0, SYNCING = 1, DONE = 2;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private int state = WAITING, done, total;
    private float shown;
    int track, accent, ok, text, muted;

    RingView(Context c) { super(c); }

    void set(int state, int done, int total) {
        this.state = state;
        this.done = done;
        this.total = total;
        setContentDescription(state == WAITING ? "Waiting for iPhone" : done + " of " + total + " received");
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
        float stroke = 14 * d, r = Math.min(w, h) / 2 - stroke;
        box.set(w / 2 - r, h / 2 - r, w / 2 + r, h / 2 + r);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(track);
        c.drawOval(box, paint);
        if (state == WAITING) {
            paint.setColor(accent);
            c.drawArc(box, (System.currentTimeMillis() % 1800) / 5f, 70, false, paint);
            postInvalidateOnAnimation();
        } else {
            float target = state == DONE || total == 0 ? 1f : Math.min(1f, done / (float) total);
            shown += (target - shown) * 0.2f;
            paint.setColor(state == DONE ? ok : accent);
            c.drawArc(box, -90, 360 * shown, false, paint);
            if (Math.abs(target - shown) > 0.002f) postInvalidateOnAnimation();
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        String big = state == WAITING ? "···" : state == DONE ? "✓" : String.valueOf(done);
        String small = state == WAITING ? "waiting" : state == DONE ? (done == 0 ? "up to date" : done + " new") : "of " + total;
        paint.setColor(state == DONE ? ok : text);
        paint.setTextSize(52 * d);
        paint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        c.drawText(big, w / 2, h / 2 + 10 * d, paint);
        paint.setColor(muted);
        paint.setTextSize(15 * d);
        c.drawText(small, w / 2, h / 2 + 40 * d, paint);
    }
}
