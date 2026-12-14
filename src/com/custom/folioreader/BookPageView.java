package com.custom.folioreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.Html;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;

public class BookPageView extends View {
    public interface Listener {
        void onPageChanged(int pageIndex, int totalPages);
        void onToggleHud();
    }

    private final List<CharSequence> pages = new ArrayList<>();
    private CharSequence fullText = "";
    private int currentPage = 0;
    private float fontSizeSp = 19f;
    private boolean serif = true;
    private int themeIdx = 0; // 0=Paper, 1=White, 2=Dark
    private Listener listener;

    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint footerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private final Paint shadowPaint = new Paint();
    private final Paint edgePaint = new Paint();

    private int bgColor, textColor, footerColor;
    private int padH = 68, padTop = 60, padBot = 76;

    // Interactive finger-tracking page turn state
    private float downX, downY;
    private boolean dragging = false;
    private int dragDir = 0; // +1 = turning to next page (dragging left), -1 = turning to prev page (dragging right)
    private float dragOffset = 0f; // 0..width (progress of turn)
    private ValueAnimator turnAnim;
    private VelocityTracker velTracker;

    public BookPageView(Context ctx) {
        super(ctx);
        float d = ctx.getResources().getDisplayMetrics().density;
        padH = Math.round(34 * d);
        padTop = Math.round(30 * d);
        padBot = Math.round(38 * d);
        footerPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, ctx.getResources().getDisplayMetrics()));
        footerPaint.setTextAlign(Paint.Align.CENTER);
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
        invalidate();
        return themeIdx == 0 ? "Бумага" : (themeIdx == 1 ? "Белая" : "Ночь");
    }

    private void applyTypography() {
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, fontSizeSp, getResources().getDisplayMetrics()));
        textPaint.setTypeface(serif ? Typeface.SERIF : Typeface.SANS_SERIF);
    }

    private void applyTheme() {
        if (themeIdx == 0) {
            bgColor = Color.parseColor("#F8F3E6");
            textColor = Color.parseColor("#2B2318");
            footerColor = Color.parseColor("#8C7D68");
        } else if (themeIdx == 1) {
            bgColor = Color.parseColor("#FFFFFF");
            textColor = Color.parseColor("#1C1C1E");
            footerColor = Color.parseColor("#8E8E93");
        } else {
            bgColor = Color.parseColor("#121214");
            textColor = Color.parseColor("#E5E5EA");
            footerColor = Color.parseColor("#636366");
        }
        bgPaint.setColor(bgColor);
        textPaint.setColor(textColor);
        footerPaint.setColor(footerColor);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0 && fullText.length() > 0) post(this::paginate);
    }

    private void paginate() {
        int availW = getWidth() - padH * 2;
        int availH = getHeight() - padTop - padBot;
        if (availW <= 100 || availH <= 100) return;

        pages.clear();
        StaticLayout layout = StaticLayout.Builder
                .obtain(fullText, 0, fullText.length(), textPaint, availW)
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
        notifyPage();
        invalidate();
    }

    private void notifyPage() {
        if (listener != null && !pages.isEmpty()) listener.onPageChanged(currentPage, pages.size());
    }

    public Bitmap captureScreenshot() {
        if (getWidth() <= 0 || getHeight() <= 0) return null;
        Bitmap bmp = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        drawPageContent(c, currentPage);
        return bmp;
    }

    private void drawPageContent(Canvas canvas, int pageIdx) {
        int w = getWidth(), h = getHeight();
        canvas.drawRect(0, 0, w, h, bgPaint);
        if (pageIdx < 0 || pageIdx >= pages.size()) return;
        int availW = Math.max(100, w - padH * 2);
        StaticLayout sl = StaticLayout.Builder
                .obtain(pages.get(pageIdx), 0, pages.get(pageIdx).length(), textPaint, availW)
                .setLineSpacing(0f, 1.48f)
                .setIncludePad(true)
                .build();
        canvas.save();
        canvas.translate(padH, padTop);
        sl.draw(canvas);
        canvas.restore();

        String foot = (pageIdx + 1) + " из " + pages.size();
        canvas.drawText(foot, w / 2f, h - padBot * 0.35f, footerPaint);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;

        if (dragDir == 0 || dragOffset <= 0f) {
            drawPageContent(canvas, currentPage);
            return;
        }

        if (dragDir > 0 && currentPage + 1 < pages.size()) {
            // Turning to NEXT page: next page is underneath, current page slides/curls left
            float edgeX = w - dragOffset;
            drawPageContent(canvas, currentPage + 1);

            // Dim underneath page slightly based on progress
            float progress = Math.max(0f, Math.min(1f, dragOffset / w));
            Paint dim = new Paint();
            dim.setColor(Color.argb(Math.round(55 * (1f - progress)), 0, 0, 0));
            canvas.drawRect(Math.max(0, edgeX), 0, w, h, dim);

            // Draw current page clipped to [0..edgeX] shifted slightly left
            canvas.save();
            canvas.clipRect(0, 0, edgeX, h);
            canvas.translate(-dragOffset * 0.25f, 0);
            drawPageContent(canvas, currentPage);
            canvas.restore();

            drawCurlShadow(canvas, edgeX, h);
        } else if (dragDir < 0 && currentPage - 1 >= 0) {
            // Turning to PREV page: current page is underneath, prev page slides/curls in from left
            float edgeX = dragOffset;
            drawPageContent(canvas, currentPage);

            float progress = Math.max(0f, Math.min(1f, dragOffset / w));
            Paint dim = new Paint();
            dim.setColor(Color.argb(Math.round(55 * progress), 0, 0, 0));
            canvas.drawRect(Math.max(0, edgeX), 0, w, h, dim);

            canvas.save();
            canvas.clipRect(0, 0, edgeX, h);
            canvas.translate(-(w - edgeX) * 0.25f, 0);
            drawPageContent(canvas, currentPage - 1);
            canvas.restore();

            drawCurlShadow(canvas, edgeX, h);
        } else {
            drawPageContent(canvas, currentPage);
        }
    }

    private void drawCurlShadow(Canvas canvas, float edgeX, int h) {
        float shadowW = Math.max(24f, getWidth() * 0.055f);
        // Drop shadow to the right of the turning page edge
        shadowPaint.setShader(new LinearGradient(
                edgeX, 0, edgeX + shadowW, 0,
                Color.argb(115, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawRect(edgeX, 0, edgeX + shadowW, h, shadowPaint);

        // Subtle paper curl highlight just to the left of the edge
        float curlW = Math.max(12f, getWidth() * 0.025f);
        edgePaint.setShader(new LinearGradient(
                edgeX - curlW, 0, edgeX, 0,
                Color.TRANSPARENT, Color.argb(40, 0, 0, 0), Shader.TileMode.CLAMP));
        canvas.drawRect(edgeX - curlW, 0, edgeX, h, edgePaint);
    }

    public void flipPage(int dir) {
        if (dir > 0 && currentPage + 1 >= pages.size()) return;
        if (dir < 0 && currentPage - 1 < 0) return;
        if (turnAnim != null && turnAnim.isRunning()) turnAnim.cancel();
        dragDir = dir;
        dragOffset = 0f;
        animateTurn(true);
    }

    private void animateTurn(boolean complete) {
        int w = Math.max(1, getWidth());
        float start = dragOffset;
        float end = complete ? w : 0f;
        long dur = Math.max(120, Math.min(340, Math.round(320f * Math.abs(end - start) / w)));
        turnAnim = ValueAnimator.ofFloat(start, end);
        turnAnim.setDuration(dur);
        turnAnim.setInterpolator(new DecelerateInterpolator());
        turnAnim.addUpdateListener(a -> {
            dragOffset = (Float) a.getAnimatedValue();
            invalidate();
        });
        turnAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (complete) {
                    currentPage = Math.max(0, Math.min(pages.size() - 1, currentPage + dragDir));
                    notifyPage();
                }
                dragDir = 0;
                dragOffset = 0f;
                invalidate();
            }
        });
        turnAnim.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (turnAnim != null && turnAnim.isRunning()) turnAnim.cancel();
            downX = e.getX();
            downY = e.getY();
            dragging = false;
            dragDir = 0;
            dragOffset = 0f;
            if (velTracker != null) velTracker.recycle();
            velTracker = VelocityTracker.obtain();
            velTracker.addMovement(e);
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (velTracker != null) velTracker.addMovement(e);
            float dx = e.getX() - downX;
            float dy = e.getY() - downY;
            if (!dragging && Math.abs(dx) > 14 && Math.abs(dx) > Math.abs(dy)) {
                if (dx < 0 && currentPage + 1 < pages.size()) {
                    dragging = true;
                    dragDir = 1;
                } else if (dx > 0 && currentPage - 1 >= 0) {
                    dragging = true;
                    dragDir = -1;
                }
            }
            if (dragging) {
                float w = getWidth();
                if (dragDir > 0) {
                    dragOffset = Math.max(0f, Math.min(w, -dx));
                } else {
                    dragOffset = Math.max(0f, Math.min(w, dx));
                }
                invalidate();
                return true;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            float vx = 0f;
            if (velTracker != null) {
                velTracker.addMovement(e);
                velTracker.computeCurrentVelocity(1000);
                vx = velTracker.getXVelocity();
                velTracker.recycle();
                velTracker = null;
            }
            if (dragging) {
                dragging = false;
                boolean fastFlick = (dragDir > 0 && vx < -500f) || (dragDir < 0 && vx > 500f);
                boolean pastHalf = dragOffset > getWidth() * 0.22f;
                animateTurn(fastFlick || pastHalf);
                return true;
            }
            float dx = e.getX() - downX;
            float dy = e.getY() - downY;
            if (Math.abs(dx) < 20 && Math.abs(dy) < 20) {
                float w = getWidth();
                if (e.getX() < w * 0.25f) flipPage(-1);
                else if (e.getX() > w * 0.75f) flipPage(1);
                else if (listener != null) listener.onToggleHud();
                return true;
            }
        }
        return super.onTouchEvent(e);
    }
}
