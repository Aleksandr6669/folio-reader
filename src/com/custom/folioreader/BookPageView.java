package com.custom.folioreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Html;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class BookPageView extends FrameLayout {
    public interface Listener {
        void onPageChanged(int pageIndex, int totalPages);
        void onToggleHud();
    }

    private final TextView pageText;
    private final TextView footerText;
    private final View flipOverlay;
    private final List<CharSequence> pages = new ArrayList<>();
    private CharSequence fullText = "";
    private int currentPage = 0;
    private float fontSizeSp = 19f;
    private boolean serif = true;
    private int themeIdx = 0; // 0=Paper, 1=White, 2=Dark
    private Listener listener;
    private float downX, downY;

    public BookPageView(Context ctx) {
        super(ctx);
        setClipChildren(false);
        setClipToPadding(false);

        pageText = new TextView(ctx);
        pageText.setLineSpacing(0f, 1.48f);
        pageText.setPadding(64, 56, 64, 72);
        addView(pageText, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        footerText = new TextView(ctx);
        footerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        footerText.setGravity(Gravity.CENTER);
        footerText.setPadding(0, 0, 0, 20);
        LayoutParams flp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        addView(footerText, flp);

        flipOverlay = new View(ctx);
        flipOverlay.setVisibility(View.GONE);
        addView(flipOverlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        applyTheme();
        applyTypography();
    }

    public void setListener(Listener l) { this.listener = l; }

    public void setHtmlContent(String html, int initialPage) {
        fullText = Html.fromHtml(html != null ? html : "", Html.FROM_HTML_MODE_LEGACY);
        currentPage = Math.max(0, initialPage);
        post(this::paginate);
    }

    public void changeFontSize(float delta) {
        fontSizeSp = Math.max(14f, Math.min(30f, fontSizeSp + delta));
        applyTypography();
        paginate();
    }

    public void toggleFont() {
        serif = !serif;
        applyTypography();
        paginate();
    }

    public String cycleTheme() {
        themeIdx = (themeIdx + 1) % 3;
        applyTheme();
        return themeIdx == 0 ? "Бумага" : (themeIdx == 1 ? "Белая" : "Ночь");
    }

    private void applyTypography() {
        pageText.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp);
        pageText.setTypeface(serif ? Typeface.SERIF : Typeface.SANS_SERIF);
    }

    private void applyTheme() {
        if (themeIdx == 0) { // Apple Books Warm Paper
            setBackgroundColor(Color.parseColor("#F8F3E6"));
            pageText.setTextColor(Color.parseColor("#2B2318"));
            footerText.setTextColor(Color.parseColor("#8C7D68"));
            flipOverlay.setBackgroundColor(Color.parseColor("#EFE7D4"));
        } else if (themeIdx == 1) { // Clean White
            setBackgroundColor(Color.parseColor("#FFFFFF"));
            pageText.setTextColor(Color.parseColor("#1C1C1E"));
            footerText.setTextColor(Color.parseColor("#8E8E93"));
            flipOverlay.setBackgroundColor(Color.parseColor("#F2F2F7"));
        } else { // Apple Books Night
            setBackgroundColor(Color.parseColor("#121214"));
            pageText.setTextColor(Color.parseColor("#E5E5EA"));
            footerText.setTextColor(Color.parseColor("#636366"));
            flipOverlay.setBackgroundColor(Color.parseColor("#1C1C1E"));
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0 && fullText.length() > 0) post(this::paginate);
    }

    private void paginate() {
        int availW = getWidth() - pageText.getPaddingLeft() - pageText.getPaddingRight();
        int availH = getHeight() - pageText.getPaddingTop() - pageText.getPaddingBottom();
        if (availW <= 100 || availH <= 100) return;

        pages.clear();
        TextPaint tp = pageText.getPaint();
        StaticLayout layout = StaticLayout.Builder
                .obtain(fullText, 0, fullText.length(), tp, availW)
                .setLineSpacing(0f, 1.48f)
                .setIncludePad(true)
                .build();

        int totalLines = layout.getLineCount();
        int startLine = 0;
        while (startLine < totalLines) {
            int startY = layout.getLineTop(startLine);
            int endLine = startLine;
            while (endLine < totalLines && (layout.getLineBottom(endLine) - startY) <= availH) {
                endLine++;
            }
            if (endLine == startLine) endLine = startLine + 1;
            int sOff = layout.getLineStart(startLine);
            int eOff = layout.getLineEnd(endLine - 1);
            pages.add(fullText.subSequence(sOff, eOff));
            startLine = endLine;
        }
        if (pages.isEmpty()) pages.add("");
        currentPage = Math.max(0, Math.min(pages.size() - 1, currentPage));
        renderCurrentPage();
    }

    private void renderCurrentPage() {
        if (pages.isEmpty()) return;
        pageText.setText(pages.get(currentPage));
        footerText.setText((currentPage + 1) + " из " + pages.size());
        if (listener != null) listener.onPageChanged(currentPage, pages.size());
    }

    public void flipPage(int dir) {
        int target = currentPage + dir;
        if (target < 0 || target >= pages.size()) return;
        currentPage = target;
        renderCurrentPage();
        animate3dFlip(dir);
    }

    private void animate3dFlip(int dir) {
        float density = getResources().getDisplayMetrics().density;
        flipOverlay.setCameraDistance(9000f * density);
        flipOverlay.setPivotX(0f);
        flipOverlay.setPivotY(getHeight() / 2f);
        flipOverlay.setVisibility(View.VISIBLE);
        flipOverlay.setAlpha(0.88f);
        float fromDeg = dir > 0 ? 0f : -135f;
        float toDeg = dir > 0 ? -135f : 0f;
        ObjectAnimator anim = ObjectAnimator.ofFloat(flipOverlay, "rotationY", fromDeg, toDeg);
        anim.setDuration(360);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                flipOverlay.setVisibility(View.GONE);
                flipOverlay.setRotationY(0f);
            }
        });
        anim.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            downX = e.getX();
            downY = e.getY();
            return true;
        } else if (e.getAction() == MotionEvent.ACTION_UP) {
            float dx = e.getX() - downX;
            float dy = e.getY() - downY;
            if (Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy)) {
                flipPage(dx < 0 ? 1 : -1);
                return true;
            }
            if (Math.abs(dx) < 20 && Math.abs(dy) < 20) {
                float w = getWidth();
                if (e.getX() < w * 0.28f) flipPage(-1);
                else if (e.getX() > w * 0.72f) flipPage(1);
                else if (listener != null) listener.onToggleHud();
                return true;
            }
        }
        return super.onTouchEvent(e);
    }
}
