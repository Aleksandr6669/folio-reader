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
        void onTextSelected(String word, String sentence, String paragraph);
        void onChapterBoundary(int dir);
    }

    private final List<CharSequence> pages = new ArrayList<>();
    private final List<StaticLayout> pageLayouts = new ArrayList<>();
    private CharSequence fullText = "";
    private int currentPage = 0;
    private float fontSizeSp = 19f;
    private boolean serif = true;
    private int themeIdx = 0; // 0=Paper, 1=White, 2=Dark
    private Listener listener;
    private final android.content.SharedPreferences prefs;
    private final android.os.Handler longPressHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean longPressFired = false;

    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint footerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private final Paint shadowPaint = new Paint();
    private final Paint edgePaint = new Paint();

    private int bgColor, textColor, footerColor;
    private int padH = 68, padTop = 60, padBot = 76;

    // Interactive finger-tracking page turn state
    private float downX, downY, curTouchY;
    private boolean dragging = false;
    private int dragDir = 0;
    private float dragOffset = 0f;
    private ValueAnimator turnAnim;
    private VelocityTracker velTracker;
    private final PageCurlHelper curlHelper = new PageCurlHelper();

    public BookPageView(Context ctx) {
        super(ctx);
        prefs = ctx.getSharedPreferences("folio_prefs", Context.MODE_PRIVATE);
        fontSizeSp = prefs.getFloat("book_font_size", 19f);
        serif = prefs.getBoolean("book_serif", true);
        themeIdx = prefs.getInt("book_theme", 0);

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
    public int getCurrentPage() { return currentPage; }
    public boolean hasNextPage() { return currentPage + 1 < pages.size(); }
    public boolean jumpToPage(int pageIdx) {
        if (pageIdx < 0 || pageIdx >= pages.size()) return false;
        currentPage = pageIdx;
        hiStart = -1;
        hiEnd = -1;
        hiPageIdx = -1;
        invalidate();
        notifyPage();
        return true;
    }
    public String getCurrentPageText() {
        if (pages.isEmpty() || currentPage < 0 || currentPage >= pages.size()) return "";
        return pages.get(currentPage).toString();
    }

    public void setHtmlContent(String html, int initialPage) {
        final String safeHtml = html != null ? html : "";
        currentPage = initialPage;
        Runnable apply = () -> {
            int maxW = Math.max(320, getWidth() - padH * 2);
            int maxH = Math.max(400, Math.round((getHeight() - padTop - padBot) * 0.78f));
            Html.ImageGetter imgGetter = source -> {
                if (source == null || !source.startsWith("data:")) return null;
                try {
                    int comma = source.indexOf(',');
                    if (comma < 0) return null;
                    byte[] bytes = android.util.Base64.decode(source.substring(comma + 1), android.util.Base64.DEFAULT);
                    android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                    int sample = 1;
                    while (opts.outWidth / sample > maxW || opts.outHeight / sample > maxH) sample *= 2;
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = sample;
                    Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
                    if (bmp == null) return null;
                    float sc = Math.min((float) maxW / Math.max(1, bmp.getWidth()), (float) maxH / Math.max(1, bmp.getHeight()));
                    if (sc > 1f) sc = 1f;
                    int dw = Math.max(1, Math.round(bmp.getWidth() * sc));
                    int dh = Math.max(1, Math.round(bmp.getHeight() * sc));
                    android.graphics.drawable.BitmapDrawable d = new android.graphics.drawable.BitmapDrawable(getResources(), bmp);
                    d.setBounds(0, 0, dw, dh);
                    return d;
                } catch (Exception e) {
                    return null;
                }
            };
            coverBitmap = null;
            coverTitle = null;
            showingNextPreview = false;
            fullText = Html.fromHtml(safeHtml, Html.FROM_HTML_MODE_LEGACY, imgGetter, null);
            paginate();
        };
        if (getWidth() > 0 && getHeight() > 0) apply.run();
        else post(apply);
    }

    private Bitmap coverBitmap = null;
    private Bitmap coverBlurred = null;
    private String coverTitle = null;
    private Bitmap cachedCoverBitmap = null;
    private Bitmap cachedCoverBlurred = null;
    private String cachedCoverTitle = null;
    private boolean prevChapterIsCover = false;
    private boolean showingNextPreview = false;

    public void setPrevChapterIsCover(boolean isCover) {
        this.prevChapterIsCover = isCover;
    }

    public void setCoverPage(Bitmap bmp, String title) {
        this.showingNextPreview = false;
        this.coverBitmap = bmp;
        this.coverBlurred = null;
        if (bmp != null && !bmp.isRecycled()) {
            try {
                Bitmap tiny = Bitmap.createScaledBitmap(bmp, 48, 48, true);
                this.coverBlurred = AppleSheet.fastBlur(tiny, 5);
                if (tiny != this.coverBlurred) tiny.recycle();
            } catch (Exception ignored) {}
        }
        this.coverTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "";
        if (this.coverBitmap != null) this.cachedCoverBitmap = this.coverBitmap;
        if (this.coverBlurred != null) this.cachedCoverBlurred = this.coverBlurred;
        if (!this.coverTitle.isEmpty()) this.cachedCoverTitle = this.coverTitle;
        this.fullText = "";
        this.pages.clear();
        this.pageLayouts.clear();
        this.pages.add(this.coverTitle);
        this.currentPage = 0;
        post(() -> {
            notifyPage();
            invalidate();
        });
    }

    public void changeFontSize(float delta) {
        fontSizeSp = Math.max(14f, Math.min(30f, fontSizeSp + delta));
        prefs.edit().putFloat("book_font_size", fontSizeSp).apply();
        applyTypography();
        paginate();
    }

    public void toggleFont() {
        setSerif(!serif);
    }

    public void setSerif(boolean s) {
        serif = s;
        prefs.edit().putBoolean("book_serif", serif).apply();
        applyTypography();
        paginate();
    }

    public boolean isSerif() { return serif; }

    public void setTheme(int idx) {
        themeIdx = Math.max(0, Math.min(2, idx));
        prefs.edit().putInt("book_theme", themeIdx).apply();
        applyTheme();
        invalidate();
    }

    public int getThemeIdx() { return themeIdx; }

    public String cycleTheme() {
        setTheme((themeIdx + 1) % 3);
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

    private final List<Integer> pageStartOffsets = new ArrayList<>();
    private final List<Integer> pageEndOffsets = new ArrayList<>();
    private int speakBaseOffset = 0;

    public String startChapterSpeechFromCurrentPage() {
        if (fullText == null || fullText.length() == 0) return "";
        if (currentPage >= 0 && currentPage < pageStartOffsets.size()) {
            speakBaseOffset = pageStartOffsets.get(currentPage);
        } else {
            speakBaseOffset = 0;
        }
        return fullText.subSequence(Math.min(speakBaseOffset, fullText.length()), fullText.length()).toString();
    }

    public void applyChapterHighlight(int relStart, int relEnd) {
        if (relStart < 0 || relEnd <= relStart || pageStartOffsets.isEmpty()) {
            setHighlightRange(-1, -1);
            return;
        }
        int absStart = speakBaseOffset + relStart;
        int absEnd = speakBaseOffset + relEnd;
        int targetPg = currentPage;
        for (int p = 0; p < pageStartOffsets.size(); p++) {
            if (absStart >= pageStartOffsets.get(p) && absStart < pageEndOffsets.get(p)) {
                targetPg = p;
                break;
            }
        }
        if (targetPg > currentPage && targetPg < pages.size()) {
            flipPage(1);
        }
        if (targetPg >= 0 && targetPg < pageStartOffsets.size()) {
            int pgS = pageStartOffsets.get(targetPg);
            int pgE = pageEndOffsets.get(targetPg);
            hiPageIdx = targetPg;
            hiStart = Math.max(0, absStart - pgS);
            hiEnd = Math.max(hiStart, Math.min(pgE - pgS, absEnd - pgS));
            postInvalidateOnAnimation();
        }
    }

    private void paginate() {
        int availW = getWidth() - padH * 2;
        int availH = getHeight() - padTop - padBot;
        if (availW <= 100 || availH <= 100) return;

        pages.clear();
        pageLayouts.clear();
        pageStartOffsets.clear();
        pageEndOffsets.clear();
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
            CharSequence sub = fullText.subSequence(sOff, eOff);
            pages.add(sub);
            pageStartOffsets.add(sOff);
            pageEndOffsets.add(eOff);
            pageLayouts.add(StaticLayout.Builder
                    .obtain(sub, 0, sub.length(), textPaint, availW)
                    .setLineSpacing(0f, 1.48f)
                    .setIncludePad(true)
                    .build());
            startLine = endLine;
        }
        if (pages.isEmpty()) {
            pages.add("");
            pageLayouts.add(StaticLayout.Builder.obtain("", 0, 0, textPaint, availW).build());
        }
        if (currentPage < 0) currentPage = pages.size() - 1;
        else currentPage = Math.max(0, Math.min(pages.size() - 1, currentPage));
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
        drawPageContent(c, currentPage, true);
        return bmp;
    }

    public Bitmap captureCleanPage() {
        if (getWidth() <= 0 || getHeight() <= 0) return null;
        Bitmap bmp = Bitmap.createBitmap(getWidth(), getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        drawPageContent(c, currentPage, false);
        return bmp;
    }

    public interface OverlayProvider {
        Bitmap getOverlayForPage(int pageIdx);
    }

    private OverlayProvider overlayProvider;
    private final Paint overlayBmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint speakHiPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path speakHiPath = new android.graphics.Path();
    private int hiStart = -1, hiEnd = -1, hiPageIdx = -1;

    public void setOverlayProvider(OverlayProvider p) { this.overlayProvider = p; }

    public void setHighlightPage(int pageIdx) {
        hiPageIdx = pageIdx;
    }

    public void setHighlightRange(int start, int end) {
        hiStart = start;
        hiEnd = end;
        if (start < 0) hiPageIdx = -1;
        else if (hiPageIdx < 0) hiPageIdx = currentPage;
        postInvalidateOnAnimation();
    }

    private void drawPageContent(Canvas canvas, int pageIdx) {
        drawPageContent(canvas, pageIdx, true);
    }

    private void drawPageContent(Canvas canvas, int pageIdx, boolean withOverlay) {
        int w = getWidth(), h = getHeight();
        if (coverTitle != null) {
            // Full-screen Cover Page: blurred frosted backdrop + full uncropped cover (fit-center)
            Paint cBg = new Paint();
            cBg.setColor(Color.parseColor("#0E1016"));
            canvas.drawRect(0, 0, w, h, cBg);
            if (coverBlurred != null && !coverBlurred.isRecycled()) {
                canvas.drawBitmap(coverBlurred, null, new android.graphics.RectF(0, 0, w, h), overlayBmpPaint);
                canvas.drawColor(Color.argb(105, 10, 12, 18));
            }
            if (coverBitmap != null && !coverBitmap.isRecycled()) {
                float bw = Math.max(1, coverBitmap.getWidth());
                float bh = Math.max(1, coverBitmap.getHeight());
                float scale = Math.min(w / bw, h / bh);
                float dw = bw * scale;
                float dh = bh * scale;
                float left = (w - dw) / 2f;
                float top = (h - dh) / 2f;
                canvas.drawBitmap(coverBitmap, null, new android.graphics.RectF(left, top, left + dw, top + dh), overlayBmpPaint);
            }
            // Smooth dark gradient at bottom so title is crisp and readable over any cover image
            Paint scrim = new Paint();
            scrim.setShader(new android.graphics.LinearGradient(
                    0, h * 0.45f, 0, h,
                    new int[]{Color.TRANSPARENT, Color.argb(180, 10, 12, 18), Color.argb(235, 10, 12, 18)},
                    new float[]{0f, 0.55f, 1f},
                    android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRect(0, h * 0.45f, w, h, scrim);

            if (!coverTitle.isEmpty()) {
                TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                tp.setColor(Color.WHITE);
                tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
                tp.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 28f, getResources().getDisplayMetrics()));
                tp.setShadowLayer(10f, 0f, 3f, Color.argb(200, 0, 0, 0));
                int maxW = Math.max(100, w - padH * 2);
                StaticLayout tl = StaticLayout.Builder
                        .obtain(coverTitle, 0, coverTitle.length(), tp, maxW)
                        .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
                        .setLineSpacing(0f, 1.2f)
                        .build();
                canvas.save();
                float ty = Math.max(h * 0.15f, h - tl.getHeight() - h * 0.12f);
                canvas.translate(padH, ty);
                tl.draw(canvas);
                canvas.restore();
            }
            if (withOverlay && overlayProvider != null) {
                Bitmap ov = overlayProvider.getOverlayForPage(pageIdx);
                if (ov != null && !ov.isRecycled()) {
                    canvas.drawBitmap(ov, null, new android.graphics.Rect(0, 0, w, h), overlayBmpPaint);
                }
            }
            return;
        }
        canvas.drawRect(0, 0, w, h, bgPaint);
        if (pageIdx < 0 || pageIdx >= pageLayouts.size()) return;
        StaticLayout sl = pageLayouts.get(pageIdx);
        canvas.save();
        canvas.translate(padH, padTop);
        if (pageIdx == hiPageIdx && hiStart >= 0 && hiEnd > hiStart) {
            int len = sl.getText().length();
            int s = Math.max(0, Math.min(len, hiStart));
            int e = Math.max(s, Math.min(len, hiEnd));
            if (e > s) {
                speakHiPath.reset();
                sl.getSelectionPath(s, e, speakHiPath);
                speakHiPaint.setColor(Color.argb(68, 56, 189, 248));
                canvas.drawPath(speakHiPath, speakHiPaint);
            }
        }
        sl.draw(canvas);
        canvas.restore();

        if (withOverlay && overlayProvider != null) {
            Bitmap ov = overlayProvider.getOverlayForPage(pageIdx);
            if (ov != null && !ov.isRecycled()) {
                canvas.drawBitmap(ov, null, new android.graphics.Rect(0, 0, w, h), overlayBmpPaint);
            }
        }

        String foot = (pageIdx + 1) + " из " + pages.size();
        canvas.drawText(foot, w / 2f, h - padBot * 0.35f, footerPaint);

        if (bookmarked && pageIdx == currentPage) {
            float d = getResources().getDisplayMetrics().density;
            float rw = 24f * d;
            float rh = 42f * d;
            float rx = w - padH * 0.85f - rw;
            float ry = 0f;
            android.graphics.Path flag = new android.graphics.Path();
            flag.moveTo(rx, ry);
            flag.lineTo(rx + rw, ry);
            flag.lineTo(rx + rw, ry + rh);
            flag.lineTo(rx + rw / 2f, ry + rh - 10f * d);
            flag.lineTo(rx, ry + rh);
            flag.close();
            Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
            fp.setColor(Color.parseColor("#FF3B30"));
            fp.setShadowLayer(4f * d, 0f, 2f * d, Color.argb(110, 0, 0, 0));
            canvas.drawPath(flag, fp);
        }
    }

    private boolean bookmarked = false;

    public void setBookmarked(boolean b) {
        if (this.bookmarked != b) {
            this.bookmarked = b;
            invalidate();
        }
    }

    private boolean hasPrevChapter = false, hasNextChapter = false;
    private StaticLayout nextChapterPreviewLayout = null;

    public void setChapterBounds(boolean prev, boolean next) {
        this.hasPrevChapter = prev;
        this.hasNextChapter = next;
    }

    public void setNextChapterPreviewHtml(String html) {
        if (html == null || html.trim().isEmpty()) {
            this.nextChapterPreviewLayout = null;
            return;
        }
        final String safe = html.length() > 4000 ? html.substring(0, 4000) : html;
        post(() -> {
            int availW = getWidth() - padH * 2;
            int availH = getHeight() - padTop - padBot;
            if (availW <= 100 || availH <= 100) return;
            try {
                CharSequence cs = Html.fromHtml(safe, Html.FROM_HTML_MODE_LEGACY);
                StaticLayout full = StaticLayout.Builder
                        .obtain(cs, 0, cs.length(), textPaint, availW)
                        .setLineSpacing(0f, 1.48f)
                        .setIncludePad(true)
                        .build();
                int endLine = 0;
                int total = full.getLineCount();
                while (endLine < total && full.getLineBottom(endLine) <= availH) endLine++;
                if (endLine <= 0 && total > 0) endLine = 1;
                if (endLine > 0) {
                    CharSequence sub = cs.subSequence(0, full.getLineEnd(endLine - 1));
                    nextChapterPreviewLayout = StaticLayout.Builder
                            .obtain(sub, 0, sub.length(), textPaint, availW)
                            .setLineSpacing(0f, 1.48f)
                            .setIncludePad(true)
                            .build();
                } else {
                    nextChapterPreviewLayout = null;
                }
            } catch (Exception e) {
                nextChapterPreviewLayout = null;
            }
        });
    }

    private void drawNextChapterPreview(Canvas canvas, int w, int h) {
        canvas.drawRect(0, 0, w, h, bgPaint);
        if (nextChapterPreviewLayout != null) {
            canvas.save();
            canvas.translate(padH, padTop);
            nextChapterPreviewLayout.draw(canvas);
            canvas.restore();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;

        if (dragDir == 0 || dragOffset <= 0f) {
            if (showingNextPreview) drawNextChapterPreview(canvas, w, h);
            else drawPageContent(canvas, currentPage);
            return;
        }

        if (dragDir > 0 && (currentPage + 1 < pages.size() || hasNextChapter)) {
            curlHelper.drawCurl(canvas, w, h, 1, dragOffset, curTouchY, bgColor,
                    c -> {
                        if (currentPage + 1 < pages.size()) drawPageContent(c, currentPage + 1);
                        else drawNextChapterPreview(c, w, h);
                    },
                    c -> drawPageContent(c, currentPage));
        } else if (dragDir < 0 && (currentPage - 1 >= 0 || hasPrevChapter)) {
            curlHelper.drawCurl(canvas, w, h, -1, dragOffset, curTouchY, bgColor,
                    c -> drawPageContent(c, currentPage),
                    c -> {
                        if (currentPage - 1 >= 0) {
                            drawPageContent(c, currentPage - 1);
                        } else if (prevChapterIsCover && (cachedCoverBitmap != null || cachedCoverTitle != null)) {
                            drawCoverPreview(c, w, h, cachedCoverBitmap, cachedCoverBlurred, cachedCoverTitle);
                        } else {
                            c.drawRect(0, 0, w, h, bgPaint);
                        }
                    });
        } else {
            drawPageContent(canvas, currentPage);
        }
    }

    private void drawCoverPreview(Canvas canvas, int w, int h, Bitmap bmp, Bitmap blur, String title) {
        Paint cBg = new Paint();
        cBg.setColor(Color.parseColor("#0E1016"));
        canvas.drawRect(0, 0, w, h, cBg);
        if (blur != null && !blur.isRecycled()) {
            canvas.drawBitmap(blur, null, new android.graphics.RectF(0, 0, w, h), overlayBmpPaint);
            canvas.drawColor(Color.argb(105, 10, 12, 18));
        }
        if (bmp != null && !bmp.isRecycled()) {
            float bw = Math.max(1, bmp.getWidth());
            float bh = Math.max(1, bmp.getHeight());
            float scale = Math.min(w / bw, h / bh);
            float dw = bw * scale, dh = bh * scale;
            canvas.drawBitmap(bmp, null, new android.graphics.RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f), overlayBmpPaint);
        }
        if (title != null && !title.isEmpty()) {
            Paint scrim = new Paint();
            scrim.setShader(new android.graphics.LinearGradient(
                    0, h * 0.45f, 0, h,
                    new int[]{Color.TRANSPARENT, Color.argb(180, 10, 12, 18), Color.argb(235, 10, 12, 18)},
                    new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRect(0, h * 0.45f, w, h, scrim);
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(Color.WHITE);
            tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
            tp.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 28f, getResources().getDisplayMetrics()));
            tp.setShadowLayer(10f, 0f, 3f, Color.argb(200, 0, 0, 0));
            StaticLayout tl = StaticLayout.Builder
                    .obtain(title, 0, title.length(), tp, Math.max(100, w - padH * 2))
                    .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(0f, 1.2f)
                    .build();
            canvas.save();
            canvas.translate(padH, Math.max(h * 0.15f, h - tl.getHeight() - h * 0.12f));
            tl.draw(canvas);
            canvas.restore();
        }
    }

    public void flipPage(int dir) {
        if (dir > 0 && currentPage + 1 >= pages.size() && !hasNextChapter) return;
        if (dir < 0 && currentPage - 1 < 0 && !hasPrevChapter) return;
        if (turnAnim != null && turnAnim.isRunning()) turnAnim.cancel();
        dragDir = dir;
        dragOffset = 0f;
        curTouchY = getHeight() * 0.72f;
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
                int finishedDir = dragDir;
                dragDir = 0;
                dragOffset = 0f;
                if (complete) {
                    if (finishedDir > 0 && currentPage + 1 >= pages.size()) {
                        showingNextPreview = true;
                        if (listener != null) listener.onChapterBoundary(1);
                    } else if (finishedDir < 0 && currentPage - 1 < 0) {
                        if (listener != null) listener.onChapterBoundary(-1);
                    } else {
                        currentPage = Math.max(0, Math.min(pages.size() - 1, currentPage + finishedDir));
                        notifyPage();
                    }
                }
                invalidate();
            }
        });
        turnAnim.start();
    }

    private final Runnable longPressRunnable = () -> {
        if (!dragging) {
            longPressFired = true;
            selectTextAt(downX, downY);
        }
    };

    private void selectTextAt(float x, float y) {
        if (currentPage < 0 || currentPage >= pageLayouts.size() || listener == null) return;
        StaticLayout sl = pageLayouts.get(currentPage);
        String txt = sl.getText().toString();
        if (txt.isEmpty()) return;
        int line = sl.getLineForVertical(Math.max(0, Math.round(y - padTop)));
        int off = sl.getOffsetForHorizontal(line, Math.max(0f, x - padH));
        if (off < 0 || off >= txt.length()) return;

        // Expand to word
        int ws = off, we = off;
        while (ws > 0 && Character.isLetterOrDigit(txt.charAt(ws - 1))) ws--;
        while (we < txt.length() && Character.isLetterOrDigit(txt.charAt(we))) we++;
        String word = txt.substring(ws, we).trim();
        if (word.isEmpty()) return;

        // Expand to sentence
        int ss = ws, se = we;
        while (ss > 0) {
            char c = txt.charAt(ss - 1);
            if (c == '.' || c == '!' || c == '?' || c == '…' || c == '\n') break;
            ss--;
        }
        while (se < txt.length()) {
            char c = txt.charAt(se);
            se++;
            if (c == '.' || c == '!' || c == '?' || c == '…' || c == '\n') break;
        }
        String sentence = txt.substring(ss, se).replaceAll("\\s+", " ").trim();
        // If sentence continues onto the next page (no terminal punctuation at page end), stitch it!
        if (se >= txt.length() && currentPage + 1 < pages.size() && !sentence.isEmpty()) {
            char last = sentence.charAt(sentence.length() - 1);
            if (last != '.' && last != '!' && last != '?' && last != '…') {
                String nextTxt = pages.get(currentPage + 1).toString();
                int ne = 0;
                while (ne < nextTxt.length()) {
                    char c = nextTxt.charAt(ne);
                    ne++;
                    if (c == '.' || c == '!' || c == '?' || c == '…' || c == '\n') break;
                }
                String tail = nextTxt.substring(0, ne).replaceAll("\\s+", " ").trim();
                if (!tail.isEmpty()) sentence = sentence + " " + tail;
            }
        }
        // Expand to paragraph
        int ps = ws, pe = we;
        while (ps > 0 && txt.charAt(ps - 1) != '\n') ps--;
        while (pe < txt.length() && txt.charAt(pe) != '\n') pe++;
        String paragraph = txt.substring(ps, pe).replaceAll("\\s+", " ").trim();

        hiPageIdx = currentPage;
        setHighlightRange(ws, we);
        listener.onTextSelected(word, sentence.isEmpty() ? word : sentence, paragraph.isEmpty() ? sentence : paragraph);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (turnAnim != null && turnAnim.isRunning()) turnAnim.cancel();
            downX = e.getX();
            downY = e.getY();
            curTouchY = downY;
            dragging = false;
            longPressFired = false;
            dragDir = 0;
            dragOffset = 0f;
            longPressHandler.removeCallbacks(longPressRunnable);
            longPressHandler.postDelayed(longPressRunnable, 420);
            if (velTracker != null) velTracker.recycle();
            velTracker = VelocityTracker.obtain();
            velTracker.addMovement(e);
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (velTracker != null) velTracker.addMovement(e);
            float dx = e.getX() - downX;
            float dy = e.getY() - downY;
            curTouchY = e.getY();
            if (Math.abs(dx) > 12 || Math.abs(dy) > 12) {
                longPressHandler.removeCallbacks(longPressRunnable);
            }
            if (longPressFired) return true;
            if (!dragging && Math.abs(dx) > 12) {
                if (dx < 0 && (currentPage + 1 < pages.size() || hasNextChapter)) {
                    dragging = true;
                    dragDir = 1;
                } else if (dx > 0 && (currentPage - 1 >= 0 || hasPrevChapter)) {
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
            longPressHandler.removeCallbacks(longPressRunnable);
            if (longPressFired) {
                longPressFired = false;
                return true;
            }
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
            if (Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy)) {
                if (dx < 0 && currentPage + 1 >= pages.size() && listener != null) {
                    listener.onChapterBoundary(1);
                    return true;
                } else if (dx > 0 && currentPage - 1 < 0 && listener != null) {
                    listener.onChapterBoundary(-1);
                    return true;
                }
            }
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
