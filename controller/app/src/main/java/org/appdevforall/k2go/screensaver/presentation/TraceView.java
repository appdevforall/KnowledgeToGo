/*
 * ============================================================================
 * Name        : TraceView.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : Screensaver. Draws the trace animation: a thin line draws the outline of the app logo,
 *               the app name writes letter by letter and fills, all holds, erases, and comes back at
 *               another place (ScreenPlaces). It redraws only while the image changes (about 30 fps);
 *               while the image is still or black it waits for the next change.
 * ============================================================================
 */
package org.appdevforall.k2go.screensaver.presentation;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.XmlResourceParser;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.PathParser;

import org.appdevforall.k2go.R;
import org.appdevforall.k2go.screensaver.domain.ScreenPlaces;
import org.xmlpull.v1.XmlPullParser;

import java.util.ArrayList;
import java.util.List;

final class TraceView extends View {

    private static final String TAG = "TraceView";
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final long FRAME_MS = 33L;

    /** One closed or open line, with its length, drawn from {@code start} for {@code dur}. */
    private static final class Line {
        final Path path;
        final PathMeasure measure;
        final float length;
        final float start;
        final float dur;
        final Paint paint;

        Line(Path contour, float start, float dur, Paint paint) {
            this.path = contour;
            this.measure = new PathMeasure(contour, false);
            this.length = measure.getLength();
            this.start = start;
            this.dur = dur;
            this.paint = paint;
        }
    }

    private static final class Letter {
        final List<Line> outline = new ArrayList<>();
        final Path fill = new Path();
    }

    private final float density;
    private final String name;
    private final List<String> logoData = new ArrayList<>();
    private final List<int[]> logoRoleAndDetail = new ArrayList<>();
    private float viewportW = 1f;
    private float viewportH = 1f;

    private final Paint framePaint;
    private final Paint headPaint;
    private final Paint detailPaint;
    private final Paint namePaint;
    private final Paint fillPaint;
    private final Paint textPaint;
    private final int background;

    private final List<Line> logo = new ArrayList<>();
    private final List<Letter> letters = new ArrayList<>();
    private final Path segment = new Path();
    private float logoW;
    private float logoH;
    private float nameW;
    private float nameTop;
    private float gap;
    private float boxW;
    private float boxH;

    private final long startMs = SystemClock.uptimeMillis();
    private final Runnable tick = this::invalidate;

    TraceView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        name = context.getString(R.string.app_name);
        background = ContextCompat.getColor(context, R.color.screensaver_background);
        framePaint = line(ContextCompat.getColor(context, R.color.screensaver_frame), 1.6f);
        headPaint = line(ContextCompat.getColor(context, R.color.screensaver_head), 1.6f);
        detailPaint = line(ContextCompat.getColor(context, R.color.screensaver_detail), 1.6f);
        namePaint = line(ContextCompat.getColor(context, R.color.screensaver_name), 1.0f);
        fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(ContextCompat.getColor(context, R.color.screensaver_name));
        textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setTypeface(nameTypeface(context));
        readLogo(context);
    }

    private Paint line(int color, float widthDp) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(widthDp * density);
        p.setColor(color);
        return p;
    }

    private static Typeface nameTypeface(Context context) {
        try {
            Typeface t = ResourcesCompat.getFont(context, R.font.atkinson_hyperlegible_bold);
            if (t != null) return t;
        } catch (RuntimeException e) {
            Log.w(TAG, "App font not available, using the default bold font", e);
        }
        return Typeface.DEFAULT_BOLD;
    }

    /** Reads the path data and fill colours of the app logo, so the logo file stays the one source. */
    @SuppressLint("ResourceType")   // A vector drawable is compiled XML: getXml reads it.
    private void readLogo(Context context) {
        List<Integer> colors = new ArrayList<>();
        try (XmlResourceParser p = context.getResources().getXml(R.drawable.splash_logo)) {
            for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
                if (ev != XmlPullParser.START_TAG) continue;
                if ("vector".equals(p.getName())) {
                    viewportW = p.getAttributeFloatValue(ANDROID_NS, "viewportWidth", 1f);
                    viewportH = p.getAttributeFloatValue(ANDROID_NS, "viewportHeight", 1f);
                } else if ("path".equals(p.getName())) {
                    String d = p.getAttributeValue(ANDROID_NS, "pathData");
                    if (d == null) continue;
                    logoData.add(d);
                    colors.add(p.getAttributeIntValue(ANDROID_NS, "fillColor", 0));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the app logo; the screensaver shows the name only", e);
            logoData.clear();
            return;
        }
        int[] c = new int[colors.size()];
        for (int i = 0; i < c.length; i++) c[i] = colors.get(i);
        int details = 0;
        for (int role : LogoRoles.roles(c)) {
            logoRoleAndDetail.add(new int[] {role, role == LogoRoles.DETAIL ? details++ : 0});
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float side = Math.min(w, h);
        logoW = Math.max(88f * density, Math.min(200f * density, 0.3f * side));
        logoH = logoW * viewportH / viewportW;
        float em = 0.23f * logoW;
        gap = 0.95f * em;
        buildLogo();
        buildName(em);
        boxW = Math.max(logoW, nameW);
        boxH = logoH + gap + (letters.isEmpty() ? 0f : -nameTop + textBottom());
    }

    private float textBottom() {
        Rect r = new Rect();
        textPaint.getTextBounds(name, 0, name.length(), r);
        return r.bottom;
    }

    private void buildLogo() {
        logo.clear();
        Matrix m = new Matrix();
        m.setScale(logoW / viewportW, logoH / viewportH);
        for (int i = 0; i < logoData.size(); i++) {
            Path path;
            try {
                path = PathParser.createPathFromPathData(logoData.get(i));
            } catch (RuntimeException e) {
                Log.w(TAG, "Bad path data in the app logo, path " + i, e);
                continue;
            }
            path.transform(m);
            int role = logoRoleAndDetail.get(i)[0];
            float[] when = LogoRoles.timing(role, logoRoleAndDetail.get(i)[1]);
            Paint paint = role == LogoRoles.HEAD ? headPaint : role == LogoRoles.DETAIL ? detailPaint : framePaint;
            addContours(path, when[0], when[1], paint, logo);
        }
    }

    private void buildName(float em) {
        letters.clear();
        textPaint.setTextSize(em);
        nameW = textPaint.measureText(name);
        Rect r = new Rect();
        textPaint.getTextBounds(name, 0, name.length(), r);
        nameTop = r.top;
        for (int i = 0; i < name.length(); i++) {
            if (Character.isWhitespace(name.charAt(i))) continue;
            Letter letter = new Letter();
            textPaint.getTextPath(name, i, i + 1, textPaint.measureText(name, 0, i), 0f, letter.fill);
            addContours(letter.fill, 0f, 1f, namePaint, letter.outline);
            letters.add(letter);
        }
    }

    private static void addContours(Path path, float start, float dur, Paint paint, List<Line> out) {
        PathMeasure pm = new PathMeasure(path, false);
        do {
            float len = pm.getLength();
            if (len <= 0f) continue;
            Path contour = new Path();
            pm.getSegment(0f, len, contour, true);
            out.add(new Line(contour, start, dur, paint));
        } while (pm.nextContour());
    }

    /** Draws the visible part of a line: from 0 to drawn while it draws, then from erased to the end. */
    private void draw(Canvas canvas, Line line, float drawn, float erased) {
        if (drawn <= 0f || erased >= 1f) return;
        float from = erased * line.length;
        float to = erased > 0f ? line.length : drawn * line.length;
        if (to <= from) return;
        if (from <= 0f && to >= line.length) {
            // A whole line is the same Path object in every frame: the renderer can cache it.
            canvas.drawPath(line.path, line.paint);
            return;
        }
        segment.rewind();
        line.measure.getSegment(from, to, segment, true);
        canvas.drawPath(segment, line.paint);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        double t = (SystemClock.uptimeMillis() - startMs) / 1000.0;
        double u = TraceCycle.phase(t);
        canvas.drawColor(background);
        if (!TraceCycle.isBlank(u)) {
            float[] at = ScreenPlaces.place(TraceCycle.cycleIndex(t), boxW, boxH, getWidth(), getHeight(), 16f * density);
            canvas.save();
            canvas.translate(at[0] + (boxW - logoW) / 2f, at[1]);
            float erased = TraceCycle.logoErased(u);
            for (Line line : logo) draw(canvas, line, TraceCycle.logoDrawn(u, line.start, line.dur), erased);
            canvas.restore();

            canvas.save();
            canvas.translate(at[0] + (boxW - nameW) / 2f, at[1] + logoH + gap - nameTop);
            for (int i = 0; i < letters.size(); i++) {
                Letter letter = letters.get(i);
                float fill = TraceCycle.letterFill(u, i);
                if (fill > 0f) {
                    fillPaint.setAlpha(Math.round(255 * fill));
                    canvas.drawPath(letter.fill, fillPaint);
                }
                float drawn = TraceCycle.letterDrawn(u, i);
                float letterErased = TraceCycle.letterErased(u, i);
                for (Line line : letter.outline) draw(canvas, line, drawn, letterErased);
            }
            canvas.restore();
        }
        double wait = TraceCycle.secondsUntilNextChange(u, letters.size());
        removeCallbacks(tick);
        postDelayed(tick, wait <= 0 ? FRAME_MS : (long) Math.ceil(wait * 1000.0));
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }
}
