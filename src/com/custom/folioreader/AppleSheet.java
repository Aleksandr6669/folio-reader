package com.custom.folioreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Apple iOS / iPadOS frosted-glass bottom sheet with smooth backdrop fade + slide-up animation.
 */
public class AppleSheet {
    private final FrameLayout parentRoot;
    private final FrameLayout overlay;
    private final LinearLayout sheetCard;
    private final LinearLayout contentBox;
    private final Context ctx;
    private boolean dismissed = false;

    public AppleSheet(FrameLayout root, String title) {
        this.parentRoot = root;
        this.ctx = root.getContext();

        overlay = new FrameLayout(ctx);
        overlay.setBackgroundColor(Color.argb(110, 8, 10, 16));
        overlay.setAlpha(0f);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> dismiss());

        sheetCard = new LinearLayout(ctx);
        sheetCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(192, 24, 26, 36));
        float r = dp(24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(dp(1), Color.argb(65, 255, 255, 255));
        sheetCard.setBackground(bg);
        sheetCard.setPadding(dp(18), dp(10), dp(18), dp(22));
        sheetCard.setClickable(true); // absorb taps inside sheet

        // Draggable header (grabber handle + title) — swipe down to dismiss any sheet!
        LinearLayout dragHeader = new LinearLayout(ctx);
        dragHeader.setOrientation(LinearLayout.VERTICAL);
        dragHeader.setPadding(0, dp(4), 0, dp(6));

        View handle = new View(ctx);
        GradientDrawable hBg = new GradientDrawable();
        hBg.setColor(Color.argb(120, 255, 255, 255));
        hBg.setCornerRadius(dp(3));
        handle.setBackground(hBg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(44), dp(5));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(10);
        dragHeader.addView(handle, hlp);

        if (title != null && !title.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText(title);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, 0, 0, dp(8));
            dragHeader.addView(tv);
        }

        final float[] dragStartY = {0f};
        dragHeader.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    dragStartY[0] = ev.getRawY();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    float dy = Math.max(0f, ev.getRawY() - dragStartY[0]);
                    sheetCard.setTranslationY(dy);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    float totalDy = ev.getRawY() - dragStartY[0];
                    if (totalDy > dp(72)) {
                        dismiss();
                    } else {
                        sheetCard.animate().translationY(0f).setDuration(180).setInterpolator(new DecelerateInterpolator()).start();
                    }
                    return true;
            }
            return false;
        });
        sheetCard.addView(dragHeader, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        contentBox = new LinearLayout(ctx);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contentBox);

        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sheetCard.addView(scroll, slp);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        overlay.addView(sheetCard, clp);
    }

    public LinearLayout getContent() { return contentBox; }

    public TextView addSectionLabel(String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text.toUpperCase());
        tv.setTextColor(Color.parseColor("#8E8E93"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(4), dp(10), dp(4), dp(6));
        contentBox.addView(tv);
        return tv;
    }

    public LinearLayout addSegmented(String[] labels, int activeIdx, SegListener listener) {
        LinearLayout seg = new LinearLayout(ctx);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(Color.parseColor("#181A22"));
        sbg.setCornerRadius(dp(12));
        sbg.setStroke(dp(1), Color.argb(28, 255, 255, 255));
        seg.setBackground(sbg);
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));

        TextView[] items = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView item = new TextView(ctx);
            item.setText(labels[i]);
            item.setGravity(Gravity.CENTER);
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            item.setTypeface(Typeface.DEFAULT_BOLD);
            item.setPadding(dp(8), dp(9), dp(8), dp(9));
            styleSegItem(item, i == activeIdx);
            item.setOnClickListener(v -> {
                for (int j = 0; j < items.length; j++) styleSegItem(items[j], j == idx);
                if (listener != null) listener.onSelect(idx);
            });
            items[i] = item;
            seg.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        contentBox.addView(seg, lp);
        return seg;
    }

    private void styleSegItem(TextView tv, boolean active) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(active ? Color.WHITE : Color.TRANSPARENT);
        gd.setCornerRadius(dp(9));
        tv.setBackground(gd);
        tv.setTextColor(active ? Color.parseColor("#0E0F12") : Color.parseColor("#9CA3AF"));
    }

    public TextView addActionRow(String label, int textColor, Runnable onClick) {
        TextView row = new TextView(ctx);
        row.setText(label);
        row.setTextColor(textColor);
        row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        row.setTypeface(Typeface.DEFAULT_BOLD);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#232632"));
        bg.setCornerRadius(dp(13));
        bg.setStroke(dp(1), Color.argb(22, 255, 255, 255));
        row.setBackground(bg);
        row.setOnClickListener(v -> {
            if (onClick != null) onClick.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        contentBox.addView(row, lp);
        return row;
    }

    public void show() {
        // Keep backdrop crisp (no full-screen blur), and apply frosted-glass blur ONLY to sheetCard!
        overlay.setBackgroundColor(Color.argb(110, 0, 0, 0));
        parentRoot.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sheetCard.setTranslationY(dp(420));
        sheetCard.post(() -> {
            try {
                int rw = parentRoot.getWidth(), rh = parentRoot.getHeight();
                int cw = sheetCard.getWidth(), ch = sheetCard.getHeight();
                if (rw > 40 && rh > 40 && cw > 20 && ch > 20) {
                    // Temporarily hide overlay to capture crisp screen behind sheetCard
                    overlay.setVisibility(View.INVISIBLE);
                    int sw = Math.max(48, rw / 10);
                    int sh = Math.max(48, rh / 10);
                    android.graphics.Bitmap fullSnap = android.graphics.Bitmap.createBitmap(sw, sh, android.graphics.Bitmap.Config.ARGB_8888);
                    android.graphics.Canvas c = new android.graphics.Canvas(fullSnap);
                    c.scale((float) sw / rw, (float) sh / rh);
                    parentRoot.draw(c);
                    overlay.setVisibility(View.VISIBLE);

                    int cropH = Math.max(8, Math.min(sh, Math.round(sh * ((float) ch / rh))));
                    int cropY = Math.max(0, sh - cropH);
                    android.graphics.Bitmap cardSnap = android.graphics.Bitmap.createBitmap(fullSnap, 0, cropY, sw, cropH);
                    fullSnap.recycle();
                    android.graphics.Bitmap blurred = fastBlur(cardSnap, 3);
                    cardSnap.recycle();
                    if (blurred != null) {
                        // Draw rounded frosted-glass card bitmap with lighter translucent tint so blur shines through
                        android.graphics.Bitmap glass = android.graphics.Bitmap.createBitmap(cw, ch, android.graphics.Bitmap.Config.ARGB_8888);
                        android.graphics.Canvas gc = new android.graphics.Canvas(glass);
                        android.graphics.Path clip = new android.graphics.Path();
                        float r = dp(24);
                        clip.addRoundRect(new android.graphics.RectF(0, 0, cw, ch),
                                new float[]{r, r, r, r, 0, 0, 0, 0}, android.graphics.Path.Direction.CW);
                        gc.clipPath(clip);
                        android.graphics.Paint bp = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
                        gc.drawBitmap(blurred, null, new android.graphics.Rect(0, 0, cw, ch), bp);
                        blurred.recycle();
                        gc.drawColor(Color.argb(115, 20, 22, 32));
                        android.graphics.Paint border = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                        border.setStyle(android.graphics.Paint.Style.STROKE);
                        border.setStrokeWidth(dp(1));
                        border.setColor(Color.argb(75, 255, 255, 255));
                        gc.drawPath(clip, border);
                        sheetCard.setBackground(new android.graphics.drawable.BitmapDrawable(ctx.getResources(), glass));
                    }
                }
            } catch (Exception ignored) {
                overlay.setVisibility(View.VISIBLE);
            }
        });
        overlay.animate().alpha(1f).setDuration(200).start();
        sheetCard.animate()
                .translationY(0f)
                .setDuration(260)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();
    }

    /** Ultra-fast 3-pass box blur (takes <2ms on small bitmaps, works on all Android versions). */
    public static android.graphics.Bitmap fastBlur(android.graphics.Bitmap src, int radius) {
        if (src == null || src.isRecycled() || radius < 1) return src;
        int w = src.getWidth(), h = src.getHeight();
        int[] pix = new int[w * h];
        int[] tmp = new int[w * h];
        src.getPixels(pix, 0, w, 0, 0, w, h);
        int div = radius * 2 + 1;
        for (int pass = 0; pass < 3; pass++) {
            // Horizontal pass
            for (int y = 0; y < h; y++) {
                int row = y * w;
                int rSum = 0, gSum = 0, bSum = 0;
                for (int i = -radius; i <= radius; i++) {
                    int p = pix[row + Math.max(0, Math.min(w - 1, i))];
                    rSum += (p >> 16) & 0xFF; gSum += (p >> 8) & 0xFF; bSum += p & 0xFF;
                }
                for (int x = 0; x < w; x++) {
                    tmp[row + x] = 0xFF000000 | ((rSum / div) << 16) | ((gSum / div) << 8) | (bSum / div);
                    int pOut = pix[row + Math.max(0, x - radius)];
                    int pIn = pix[row + Math.min(w - 1, x + radius + 1)];
                    rSum += ((pIn >> 16) & 0xFF) - ((pOut >> 16) & 0xFF);
                    gSum += ((pIn >> 8) & 0xFF) - ((pOut >> 8) & 0xFF);
                    bSum += (pIn & 0xFF) - (pOut & 0xFF);
                }
            }
            // Vertical pass
            for (int x = 0; x < w; x++) {
                int rSum = 0, gSum = 0, bSum = 0;
                for (int i = -radius; i <= radius; i++) {
                    int p = tmp[Math.max(0, Math.min(h - 1, i)) * w + x];
                    rSum += (p >> 16) & 0xFF; gSum += (p >> 8) & 0xFF; bSum += p & 0xFF;
                }
                for (int y = 0; y < h; y++) {
                    pix[y * w + x] = 0xFF000000 | ((rSum / div) << 16) | ((gSum / div) << 8) | (bSum / div);
                    int pOut = tmp[Math.max(0, y - radius) * w + x];
                    int pIn = tmp[Math.min(h - 1, y + radius + 1) * w + x];
                    rSum += ((pIn >> 16) & 0xFF) - ((pOut >> 16) & 0xFF);
                    gSum += ((pIn >> 8) & 0xFF) - ((pOut >> 8) & 0xFF);
                    bSum += (pIn & 0xFF) - (pOut & 0xFF);
                }
            }
        }
        android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        out.setPixels(pix, 0, w, 0, 0, w, h);
        return out;
    }

    public void dismiss() {
        if (dismissed) return;
        dismissed = true;
        overlay.animate().alpha(0f).setDuration(180).start();
        sheetCard.animate()
                .translationY(dp(420))
                .setDuration(200)
                .setInterpolator(new DecelerateInterpolator())
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        parentRoot.removeView(overlay);
                    }
                }).start();
    }

    public interface SegListener {
        void onSelect(int index);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }
}
