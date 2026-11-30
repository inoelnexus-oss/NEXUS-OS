package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;

/**
 * Interactive Circular Profile Photo Editor:
 * - Touch pan + two-finger pinch zoom + zoom slider + -90/+90 rotate + fine angle slider
 * - Live circular mini-preview showing exactly how the profile frame will look before saving
 * - Zero external dependencies; renders a crisp 512x512 output image into app storage
 */
final class AvatarCropEditor {

    static void openUri(Activity a, Uri sourceUri, int ringColor, java.util.function.Consumer<String> onSaved) {
        if (a == null || sourceUri == null) return;
        App.io.execute(() -> {
            Bitmap bmp = decodeUriWithExif(a, sourceUri);
            App.main.post(() -> {
                if (bmp == null) {
                    Toast.makeText(a, App.t(R.string.profiles_avatar_err), Toast.LENGTH_SHORT).show();
                    return;
                }
                showEditorDialog(a, bmp, ringColor, onSaved);
            });
        });
    }

    static void openFile(Activity a, String filePath, int ringColor, java.util.function.Consumer<String> onSaved) {
        if (a == null || filePath == null || filePath.isEmpty()) return;
        App.io.execute(() -> {
            Bitmap bmp = decodeFileWithExif(filePath);
            App.main.post(() -> {
                if (bmp == null) {
                    Toast.makeText(a, App.t(R.string.profiles_avatar_err), Toast.LENGTH_SHORT).show();
                    return;
                }
                showEditorDialog(a, bmp, ringColor, onSaved);
            });
        });
    }

    private static Bitmap decodeUriWithExif(Context c, Uri uri) {
        try {
            int orient = 0;
            try (InputStream exIn = c.getContentResolver().openInputStream(uri)) {
                if (exIn != null) orient = readExifRotation(new ExifInterface(exIn));
            } catch (Exception ignored) { }

            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream s1 = c.getContentResolver().openInputStream(uri)) {
                if (s1 == null) return null;
                BitmapFactory.decodeStream(s1, null, o);
            }
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 1400) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;

            Bitmap raw;
            try (InputStream s2 = c.getContentResolver().openInputStream(uri)) {
                if (s2 == null) return null;
                raw = BitmapFactory.decodeStream(s2, null, o);
            }
            return applyOrientation(raw, orient);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decodeFileWithExif(String path) {
        try {
            int orient = 0;
            try {
                orient = readExifRotation(new ExifInterface(path));
            } catch (Exception ignored) { }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 1400) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            return applyOrientation(BitmapFactory.decodeFile(path, o), orient);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int readExifRotation(ExifInterface exif) {
        int val = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        switch (val) {
            case ExifInterface.ORIENTATION_ROTATE_90: return 90;
            case ExifInterface.ORIENTATION_ROTATE_180: return 180;
            case ExifInterface.ORIENTATION_ROTATE_270: return 270;
            default: return 0;
        }
    }

    private static Bitmap applyOrientation(Bitmap src, int deg) {
        if (src == null || deg == 0) return src;
        Matrix m = new Matrix();
        m.postRotate(deg);
        Bitmap out = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
        if (out != src) src.recycle();
        return out;
    }

    private static void showEditorDialog(Activity a, Bitmap src, int ringColor, java.util.function.Consumer<String> onSaved) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Home.BG);
        root.setPadding(Home.dp(a, 14), Home.dp(a, 10), Home.dp(a, 14), Home.dp(a, 10));

        // Header: Live Circular Mini-Preview + Stats
        LinearLayout topPreview = new LinearLayout(a);
        topPreview.setGravity(Gravity.CENTER_VERTICAL);
        topPreview.setPadding(Home.dp(a, 10), Home.dp(a, 8), Home.dp(a, 10), Home.dp(a, 8));
        GradientDrawable hbg = new GradientDrawable();
        hbg.setColor(Home.CARD);
        hbg.setCornerRadius(Home.dp(a, 12));
        hbg.setStroke(Home.dp(a, 1), Home.BORDER);
        topPreview.setBackground(hbg);

        FrameLayout miniRing = new FrameLayout(a);
        GradientDrawable ringBg = new GradientDrawable();
        ringBg.setShape(GradientDrawable.OVAL);
        ringBg.setColor(Home.BG);
        ringBg.setStroke(Home.dp(a, 3), ringColor);
        miniRing.setBackground(ringBg);
        int st = Home.dp(a, 3);
        miniRing.setPadding(st, st, st, st);

        ImageView miniPreview = new ImageView(a);
        miniPreview.setScaleType(ImageView.ScaleType.FIT_XY);
        Profiles.makeCircular(miniPreview);
        miniRing.addView(miniPreview, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(Home.dp(a, 54), Home.dp(a, 54));
        mlp.rightMargin = Home.dp(a, 12);
        topPreview.addView(miniRing, mlp);

        LinearLayout infoCol = new LinearLayout(a);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        TextView previewTitle = new TextView(a);
        previewTitle.setText(App.t(R.string.crop_preview_label));
        previewTitle.setTextColor(Home.TEXT);
        previewTitle.setTextSize(13);
        previewTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        infoCol.addView(previewTitle);

        TextView statsText = new TextView(a);
        statsText.setTextColor(Home.ACCENT_LIGHT);
        statsText.setTextSize(11);
        infoCol.addView(statsText);

        TextView dragHint = new TextView(a);
        dragHint.setText(App.t(R.string.crop_drag_hint));
        dragHint.setTextColor(Home.MUTED);
        dragHint.setTextSize(10);
        infoCol.addView(dragHint);
        topPreview.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(topPreview);

        // Main Interactive Crop Canvas
        final CropView crop = new CropView(a, src, ringColor);
        LinearLayout.LayoutParams cvp = new LinearLayout.LayoutParams(-1, Home.dp(a, 240));
        cvp.topMargin = Home.dp(a, 8);
        cvp.bottomMargin = Home.dp(a, 8);
        root.addView(crop, cvp);

        // Controls: Zoom SeekBar + Rotate Buttons + Fine Angle SeekBar
        LinearLayout zoomRow = new LinearLayout(a);
        zoomRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView zLabel = label(a, "🔍 " + App.t(R.string.crop_zoom));
        zoomRow.addView(zLabel);
        SeekBar zoomSeek = new SeekBar(a);
        zoomSeek.setMax(450); // maps 0.50x .. 5.00x
        zoomRow.addView(zoomSeek, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(zoomRow);

        LinearLayout angleRow = new LinearLayout(a);
        angleRow.setGravity(Gravity.CENTER_VERTICAL);
        angleRow.addView(label(a, "🎯 " + App.t(R.string.crop_angle)));
        SeekBar angleSeek = new SeekBar(a);
        angleSeek.setMax(90); // maps -45° .. +45° (center 45 = 0°)
        angleSeek.setProgress(45);
        angleRow.addView(angleSeek, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(angleRow);

        LinearLayout btnRow = new LinearLayout(a);
        btnRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(-1, -2);
        brp.topMargin = Home.dp(a, 6);
        root.addView(btnRow, brp);

        TextView rotLeft = pillBtn(a, "↺ -90°", Home.CARD_HI);
        TextView rotRight = pillBtn(a, "↻ +90°", Home.CARD_HI);
        TextView resetBtn = pillBtn(a, "⟲ " + App.t(R.string.crop_reset), Home.CARD);
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, -2, 1);
        b1.rightMargin = Home.dp(a, 6);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, -2, 1);
        b2.rightMargin = Home.dp(a, 6);
        btnRow.addView(rotLeft, b1);
        btnRow.addView(rotRight, b2);
        btnRow.addView(resetBtn, new LinearLayout.LayoutParams(0, -2, 1));

        final boolean[] syncing = {false};
        final Runnable refreshPreview = () -> {
            syncing[0] = true;
            int zp = Math.max(0, Math.min(450, Math.round((crop.userScale - 0.5f) * 100f)));
            zoomSeek.setProgress(zp);
            int totalDeg = Math.round(crop.baseDeg + crop.fineDeg);
            statsText.setText(String.format(Locale.US, "Zoom %.2fx  ·  %d°", crop.userScale, ((totalDeg % 360) + 360) % 360));
            Bitmap prev = crop.renderCropped(144);
            if (prev != null) miniPreview.setImageBitmap(prev);
            syncing[0] = false;
        };

        crop.onChanged = refreshPreview;
        crop.post(refreshPreview);

        zoomSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (!fromUser || syncing[0]) return;
                crop.setUserScale(0.5f + p / 100f);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });

        angleSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (!fromUser || syncing[0]) return;
                crop.setFineAngle(p - 45f);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });

        rotLeft.setOnClickListener(v -> crop.rotateBy(-90));
        rotRight.setOnClickListener(v -> crop.rotateBy(90));
        resetBtn.setOnClickListener(v -> {
            angleSeek.setProgress(45);
            crop.resetTransform();
        });

        AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle("✂  " + App.t(R.string.crop_title))
            .setView(root)
            .setPositiveButton(App.t(R.string.home_save), (d, w) -> {
                Bitmap outBmp = crop.renderCropped(512);
                src.recycle();
                if (outBmp == null) {
                    Toast.makeText(a, App.t(R.string.profiles_avatar_err), Toast.LENGTH_SHORT).show();
                    return;
                }
                App.io.execute(() -> {
                    String saved = saveCroppedBitmap(outBmp);
                    outBmp.recycle();
                    App.main.post(() -> {
                        if (saved.isEmpty()) {
                            Toast.makeText(a, App.t(R.string.profiles_avatar_err), Toast.LENGTH_SHORT).show();
                        } else {
                            LevelsRewards.recordStat("avatar_edit", 1);
                            Profiles.awardXp(15, false);
                            onSaved.accept(saved);
                        }
                    });
                });
            })
            .setNegativeButton(android.R.string.cancel, (d, w) -> src.recycle())
            .create();
        dlg.setOnCancelListener(d -> src.recycle());
        dlg.show();
    }

    private static String saveCroppedBitmap(Bitmap bmp) {
        try {
            File out = new File(Profiles.avatarDir(), "av_" + System.currentTimeMillis() + ".jpg");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 94, fos);
            }
            return out.getAbsolutePath();
        } catch (Exception e) {
            return "";
        }
    }

    private static TextView label(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(Home.MUTED);
        t.setTextSize(11);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setPadding(0, 0, Home.dp(c, 8), 0);
        return t;
    }

    private static TextView pillBtn(Context c, String text, int bgColor) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(Home.TEXT);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setPadding(Home.dp(c, 8), Home.dp(c, 8), Home.dp(c, 8), Home.dp(c, 8));
        t.setBackground(Home.rounded(bgColor, Home.dp(c, 10)));
        t.setFocusable(true);
        t.setClickable(true);
        return t;
    }

    /** Interactive pan + pinch-zoom + rotation viewport with circular mask overlay. */
    private static final class CropView extends View {
        final Bitmap bmp;
        final int ringColor;
        final Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Matrix drawMatrix = new Matrix();
        final Path clipPath = new Path();
        final ScaleGestureDetector scaleDetector;

        float baseScale = 1f;
        float userScale = 1f;
        int baseDeg = 0;
        float fineDeg = 0f;
        float panX = 0f, panY = 0f;
        float lastX, lastY;
        boolean dragging = false;
        Runnable onChanged;

        CropView(Context c, Bitmap bmp, int ringColor) {
            super(c);
            this.bmp = bmp;
            this.ringColor = ringColor;
            shadePaint.setColor(0xAA070B14);
            shadePaint.setStyle(Paint.Style.FILL);
            ringPaint.setColor(ringColor);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(Home.dp(c, 2.5f));
            gridPaint.setColor(0x44FFFFFF);
            gridPaint.setStyle(Paint.Style.STROKE);
            gridPaint.setStrokeWidth(1.5f);
            setBackgroundColor(0xFF05080F);

            scaleDetector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    setUserScale(userScale * detector.getScaleFactor());
                    return true;
                }
            });
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            computeBaseScale();
            if (onChanged != null) post(onChanged);
        }

        private float cropRadius() {
            return Math.min(getWidth(), getHeight()) * 0.41f;
        }

        private void computeBaseScale() {
            float d = cropRadius() * 2f;
            if (d <= 0 || bmp.isRecycled()) return;
            float minSide = Math.min(bmp.getWidth(), bmp.getHeight());
            baseScale = minSide > 0 ? (d / minSide) : 1f;
        }

        void setUserScale(float s) {
            userScale = Math.max(0.5f, Math.min(5.0f, s));
            invalidate();
            if (onChanged != null) onChanged.run();
        }

        void rotateBy(int delta) {
            baseDeg = (baseDeg + delta) % 360;
            invalidate();
            if (onChanged != null) onChanged.run();
        }

        void setFineAngle(float deg) {
            fineDeg = deg;
            invalidate();
            if (onChanged != null) onChanged.run();
        }

        void resetTransform() {
            userScale = 1f;
            baseDeg = 0;
            fineDeg = 0f;
            panX = 0f;
            panY = 0f;
            invalidate();
            if (onChanged != null) onChanged.run();
        }

        private void buildMatrix(Matrix out, float cx, float cy, float scaleFactor) {
            out.reset();
            float s = baseScale * userScale * scaleFactor;
            out.postTranslate(-bmp.getWidth() / 2f, -bmp.getHeight() / 2f);
            out.postRotate(baseDeg + fineDeg);
            out.postScale(s, s);
            out.postTranslate(cx + panX * scaleFactor, cy + panY * scaleFactor);
        }

        Bitmap renderCropped(int sizePx) {
            if (bmp.isRecycled() || getWidth() <= 0 || getHeight() <= 0) return null;
            float d = cropRadius() * 2f;
            if (d <= 0) return null;
            Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawColor(Color.BLACK);
            Matrix m = new Matrix();
            float factor = sizePx / d;
            buildMatrix(m, sizePx / 2f, sizePx / 2f, factor);
            c.drawBitmap(bmp, m, imgPaint);
            return out;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            scaleDetector.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX();
                    lastY = e.getY();
                    dragging = true;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!scaleDetector.isInProgress() && e.getPointerCount() == 1) {
                        float dx = e.getX() - lastX;
                        float dy = e.getY() - lastY;
                        panX += dx;
                        panY += dy;
                        float maxPan = Math.max(getWidth(), getHeight()) * 0.9f;
                        panX = Math.max(-maxPan, Math.min(maxPan, panX));
                        panY = Math.max(-maxPan, Math.min(maxPan, panY));
                        lastX = e.getX();
                        lastY = e.getY();
                        invalidate();
                        if (onChanged != null) onChanged.run();
                    } else {
                        lastX = e.getX();
                        lastY = e.getY();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    return true;
            }
            return super.onTouchEvent(e);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (bmp.isRecycled()) return;
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = cropRadius();

            buildMatrix(drawMatrix, cx, cy, 1f);
            canvas.drawBitmap(bmp, drawMatrix, imgPaint);

            // Darken outside circular crop aperture using Even-Odd path fill
            clipPath.reset();
            clipPath.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
            clipPath.addCircle(cx, cy, r, Path.Direction.CCW);
            clipPath.setFillType(Path.FillType.EVEN_ODD);
            canvas.drawPath(clipPath, shadePaint);

            if (dragging) {
                RectF box = new RectF(cx - r, cy - r, cx + r, cy + r);
                canvas.save();
                Path circleOnly = new Path();
                circleOnly.addCircle(cx, cy, r, Path.Direction.CW);
                canvas.clipPath(circleOnly);
                canvas.drawLine(box.left, cy - r / 3f, box.right, cy - r / 3f, gridPaint);
                canvas.drawLine(box.left, cy + r / 3f, box.right, cy + r / 3f, gridPaint);
                canvas.drawLine(cx - r / 3f, box.top, cx - r / 3f, box.bottom, gridPaint);
                canvas.drawLine(cx + r / 3f, box.top, cx + r / 3f, box.bottom, gridPaint);
                canvas.restore();
            }

            canvas.drawCircle(cx, cy, r, ringPaint);
        }
    }
}
