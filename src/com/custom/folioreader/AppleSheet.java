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
    public static boolean beigeTheme = false;

    private final FrameLayout parentRoot;
    private final FrameLayout overlay;
    private final LinearLayout sheetCard;
    private final ScrollView scroll;
    private final LinearLayout contentBox;
    private LinearLayout activeBox;
    private final Context ctx;
    private boolean dismissed = false;

    public AppleSheet(FrameLayout root, String title) {
        this.parentRoot = root;
        this.ctx = root.getContext();

        overlay = new FrameLayout(ctx);
        overlay.setBackgroundColor(beigeTheme ? Color.argb(120, 43, 35, 24) : Color.argb(150, 0, 0, 0));
        overlay.setAlpha(0f);
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> dismiss());

        sheetCard = new LinearLayout(ctx);
        sheetCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(beigeTheme ? Color.parseColor("#F4ECE0") : Color.parseColor("#181A22"));
        float r = dp(24);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(dp(1), beigeTheme ? Color.argb(45, 43, 35, 24) : Color.argb(40, 255, 255, 255));
        sheetCard.setBackground(bg);
        sheetCard.setPadding(dp(18), dp(10), dp(18), dp(22));
        sheetCard.setClickable(true); // absorb taps inside sheet

        // Draggable header (grabber handle + title) — swipe down to dismiss any sheet!
        LinearLayout dragHeader = new LinearLayout(ctx);
        dragHeader.setOrientation(LinearLayout.VERTICAL);
        dragHeader.setPadding(0, dp(4), 0, dp(6));

        View handle = new View(ctx);
        GradientDrawable hBg = new GradientDrawable();
        hBg.setColor(beigeTheme ? Color.argb(90, 43, 35, 24) : Color.argb(120, 255, 255, 255));
        hBg.setCornerRadius(dp(3));
        handle.setBackground(hBg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(44), dp(5));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(10);
        dragHeader.addView(handle, hlp);

        if (title != null && !title.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText(title);
            tv.setTextColor(beigeTheme ? Color.parseColor("#2B2318") : Color.WHITE);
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

        scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        contentBox = new LinearLayout(ctx);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        activeBox = contentBox;
        scroll.addView(contentBox);

        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sheetCard.addView(scroll, slp);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        overlay.addView(sheetCard, clp);

        // Lift sheet above soft keyboard even in immersive fullscreen mode
        overlay.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (dismissed) return;
            android.graphics.Rect vis = new android.graphics.Rect();
            parentRoot.getWindowVisibleDisplayFrame(vis);
            int screenH = parentRoot.getRootView().getHeight();
            int kbH = screenH - vis.bottom;
            int extraBottom = kbH > screenH * 0.15f ? kbH : 0;
            int targetPad = dp(22) + extraBottom;
            if (sheetCard.getPaddingBottom() != targetPad) {
                sheetCard.setPadding(dp(18), dp(10), dp(18), targetPad);
            }
        });
    }

    public LinearLayout getContent() { return activeBox; }

    public int getScrollY() { return scroll != null ? scroll.getScrollY() : 0; }

    public void scrollToY(int y) {
        if (scroll != null && y > 0) {
            scroll.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    scroll.getViewTreeObserver().removeOnPreDrawListener(this);
                    scroll.scrollTo(0, y);
                    return true;
                }
            });
        }
    }

    public LinearLayout beginSection(String title) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(beigeTheme ? Color.parseColor("#ECE1CE") : Color.parseColor("#1E212B"));
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), beigeTheme ? Color.argb(35, 43, 35, 24) : Color.argb(24, 255, 255, 255));
        card.setBackground(bg);
        card.setPadding(dp(12), dp(10), dp(12), dp(6));

        if (title != null && !title.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText(title.toUpperCase());
            tv.setTextColor(beigeTheme ? Color.parseColor("#7A6A56") : Color.parseColor("#9CA3AF"));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(dp(4), dp(2), dp(4), dp(8));
            card.addView(tv);
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        contentBox.addView(card, lp);
        activeBox = card;
        return card;
    }

    public void endSection() {
        activeBox = contentBox;
    }

    public TextView addSectionLabel(String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text.toUpperCase());
        tv.setTextColor(beigeTheme ? Color.parseColor("#7A6A56") : Color.parseColor("#8E8E93"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(4), dp(10), dp(4), dp(6));
        activeBox.addView(tv);
        return tv;
    }

    public View addSegmented(String[] labels, int activeIdx, SegListener listener) {
        FrameLayout container = new FrameLayout(ctx);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(beigeTheme ? Color.parseColor("#E7DAC5") : Color.parseColor("#181A22"));
        sbg.setCornerRadius(dp(12));
        sbg.setStroke(dp(1), beigeTheme ? Color.argb(35, 43, 35, 24) : Color.argb(28, 255, 255, 255));
        container.setBackground(sbg);
        container.setPadding(dp(3), dp(3), dp(3), dp(3));

        View indicator = new View(ctx);
        GradientDrawable indBg = new GradientDrawable();
        indBg.setColor(beigeTheme ? Color.parseColor("#A68665") : Color.WHITE);
        indBg.setCornerRadius(dp(9));
        indicator.setBackground(indBg);
        container.addView(indicator, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout seg = new LinearLayout(ctx);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        TextView[] items = new TextView[labels.length];
        final int[] curIdx = {Math.max(0, Math.min(labels.length - 1, activeIdx))};

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView item = new TextView(ctx);
            item.setText(labels[i]);
            item.setGravity(Gravity.CENTER);
            item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            item.setTypeface(Typeface.DEFAULT_BOLD);
            item.setPadding(dp(8), dp(9), dp(8), dp(9));
            styleSegText(item, i == curIdx[0]);
            item.setOnClickListener(v -> {
                if (curIdx[0] == idx) return;
                curIdx[0] = idx;
                for (int j = 0; j < items.length; j++) styleSegText(items[j], j == idx);
                int w = seg.getWidth();
                if (w > 0 && labels.length > 0) {
                    float targetX = idx * (w / (float) labels.length);
                    indicator.animate()
                            .translationX(targetX)
                            .setDuration(220)
                            .setInterpolator(new DecelerateInterpolator(1.5f))
                            .start();
                }
                if (listener != null) listener.onSelect(idx);
            });
            items[i] = item;
            seg.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        container.addView(seg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        seg.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) -> {
            int w = r - l;
            int h = b - t;
            if (w > 0 && h > 0 && labels.length > 0) {
                int itemW = Math.round(w / (float) labels.length);
                FrameLayout.LayoutParams ilp = (FrameLayout.LayoutParams) indicator.getLayoutParams();
                if (ilp.width != itemW || ilp.height != h) {
                    ilp.width = itemW;
                    ilp.height = h;
                    indicator.setLayoutParams(ilp);
                }
                indicator.setTranslationX(curIdx[0] * (w / (float) labels.length));
            }
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        activeBox.addView(container, lp);
        return container;
    }

    private void styleSegText(TextView tv, boolean active) {
        if (beigeTheme) {
            tv.setTextColor(active ? Color.parseColor("#F8F3E6") : Color.parseColor("#5C4D3C"));
        } else {
            tv.setTextColor(active ? Color.parseColor("#0E0F12") : Color.parseColor("#9CA3AF"));
        }
    }

    public TextView addExpandableRow(String label, LinearLayout dropdownContent) {
        TextView row = addActionRow(label + "  ›", Color.WHITE, null);
        dropdownContent.setVisibility(View.GONE);
        dropdownContent.setAlpha(0f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.bottomMargin = dp(8);
        activeBox.addView(dropdownContent, dlp);

        final boolean[] open = {false};
        row.setOnClickListener(v -> {
            open[0] = !open[0];
            String cur = row.getText().toString();
            String base = cur.replaceAll("\\s+[›⌄]$", "");
            if (open[0]) {
                row.setText(base + "  ⌄");
                dropdownContent.setVisibility(View.VISIBLE);
                dropdownContent.setAlpha(0f);
                dropdownContent.setTranslationY(-dp(10));
                dropdownContent.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(220)
                        .setInterpolator(new DecelerateInterpolator(1.5f))
                        .setListener(null)
                        .start();
            } else {
                row.setText(base + "  ›");
                dropdownContent.animate()
                        .alpha(0f)
                        .translationY(-dp(8))
                        .setDuration(160)
                        .setInterpolator(new DecelerateInterpolator())
                        .setListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator animation) {
                                if (!open[0]) dropdownContent.setVisibility(View.GONE);
                            }
                        })
                        .start();
            }
        });
        return row;
    }

    public TextView addActionRow(String label, int textColor, Runnable onClick) {
        TextView row = new TextView(ctx);
        row.setText(label);
        int resolvedColor = textColor;
        if (beigeTheme && (textColor == Color.WHITE
                || textColor == Color.parseColor("#D1D5DB")
                || textColor == Color.parseColor("#A1A1AA")
                || textColor == Color.parseColor("#9CA3AF"))) {
            resolvedColor = Color.parseColor("#2B2318");
        }
        row.setTextColor(resolvedColor);
        row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        row.setTypeface(Typeface.DEFAULT_BOLD);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(beigeTheme ? Color.parseColor("#E7DAC5") : Color.parseColor("#232632"));
        bg.setCornerRadius(dp(13));
        bg.setStroke(dp(1), beigeTheme ? Color.argb(35, 43, 35, 24) : Color.argb(22, 255, 255, 255));
        row.setBackground(bg);
        row.setOnClickListener(v -> {
            if (onClick != null) onClick.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        activeBox.addView(row, lp);
        return row;
    }

    public void show() {
        parentRoot.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sheetCard.setTranslationY(dp(420));
        overlay.animate().alpha(1f).setDuration(200).start();
        sheetCard.animate()
                .translationY(0f)
                .setDuration(260)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();
    }

    public void showImmediate() {
        parentRoot.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.setAlpha(1f);
        sheetCard.setTranslationY(0f);
    }

    public void dismissImmediate() {
        if (dismissed) return;
        dismissed = true;
        parentRoot.removeView(overlay);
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
