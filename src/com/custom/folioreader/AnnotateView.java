package com.custom.folioreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;

public class AnnotateView extends View {
    public static final int TOOL_PAN = 0;
    public static final int TOOL_PEN = 1;       // Smooth fountain/cursive pen
    public static final int TOOL_PENCIL = 2;    // Fine sharp pencil
    public static final int TOOL_HIGHLIGHT = 3; // Semi-transparent marker
    public static final int TOOL_TEXT = 4;      // Live inline editable text
    public static final int TOOL_CHECK = 5;     // ✓ Movable/editable checkmark
    public static final int TOOL_CROSS = 6;     // ✕ Movable/editable cross
    public static final int TOOL_CIRCLE = 7;    // ○ Movable/editable circle
    public static final int TOOL_LINE = 8;      // Straight underline / line
    public static final int TOOL_RECT = 9;      // Rectangle box
    public static final int TOOL_ERASER = 10;   // Eraser

    public static class AnnotItem {
        public int type; // TOOL_TEXT, TOOL_CHECK, TOOL_CROSS, TOOL_CIRCLE
        public float x, y; // bitmap coordinates
        public String text = "";
        public int color;
        public float size; // textSizePx for TEXT, radius for stamps
        public int fontIdx; // 0=Sans, 1=Bold, 2=Italic, 3=Serif
    }

    public interface PageListener {
        void onToggleHud();
        boolean canFlip(int dir);
        Bitmap getAdjacentPageBitmap(int dir);
        void onFlipCompleted(int dir);
    }

    public interface ElementListener {
        void onElementSelected(AnnotItem item, boolean requestKeyboard);
    }

    private Bitmap bgBitmap;
    private Bitmap overlayBitmap;
    private Canvas overlayCanvas;
    private final List<Bitmap> undoStack = new ArrayList<>();
    private final List<Bitmap> redoStack = new ArrayList<>();
    private final List<AnnotItem> items = new ArrayList<>();
    private AnnotItem selectedItem = null;

    private boolean editMode = false;
    private int tool = TOOL_PEN;
    private int color = Color.parseColor("#1D4ED8");
    private float strokeWidth = 3.0f;
    private float textSizePx = 30f;
    private int textFontIdx = 0;
    private float zoom = 1.0f;
    private float panX = 0f, panY = 0f;

    private float startBmpX, startBmpY, curBmpX, curBmpY;
    private float lastTouchX, lastTouchY;
    private float lastMidX, lastMidY;
    private boolean twoFingerMode = false;
    private boolean draggingShape = false;
    private boolean draggingItem = false;
    private float dragItemOffX, dragItemOffY;
    private Path currentPath;

    // Interactive finger-tracking page turn state (Reading Mode)
    private float downX, downY, curTouchY;
    private boolean draggingPage = false;
    private int dragDir = 0;
    private float dragOffset = 0f;
    private Bitmap adjacentBitmap;
    private ValueAnimator turnAnim;
    private VelocityTracker velTracker;
    private final PageCurlHelper curlHelper = new PageCurlHelper();

    private final ScaleGestureDetector scaleDetector;
    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint previewPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint selBoxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleTxtPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dstRect = new RectF();
    private final RectF adjRect = new RectF();
    private final RectF selViewRect = new RectF();
    private Runnable onModifiedListener;
    private PageListener pageListener;
    private ElementListener elementListener;

    public AnnotateView(Context ctx) {
        super(ctx);
        setBackgroundColor(Color.parseColor("#111216"));
        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);
        previewPaint.setStyle(Paint.Style.STROKE);
        previewPaint.setStrokeCap(Paint.Cap.ROUND);
        previewPaint.setStrokeJoin(Paint.Join.ROUND);

        selBoxPaint.setStyle(Paint.Style.STROKE);
        selBoxPaint.setColor(Color.parseColor("#0A84FF"));
        selBoxPaint.setStrokeWidth(3f);
        selBoxPaint.setPathEffect(new DashPathEffect(new float[]{10f, 8f}, 0f));

        handleTxtPaint.setColor(Color.WHITE);
        handleTxtPaint.setTextAlign(Paint.Align.CENTER);
        handleTxtPaint.setTextSize(26f);
        handleTxtPaint.setTypeface(Typeface.DEFAULT_BOLD);

        scaleDetector = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoom = Math.max(1.0f, Math.min(4.5f, zoom * d.getScaleFactor()));
                if (zoom <= 1.02f) { panX = 0f; panY = 0f; }
                invalidate();
                return true;
            }
        });
    }

    public void setOnModifiedListener(Runnable r) { this.onModifiedListener = r; }
    public void setPageListener(PageListener l) { this.pageListener = l; }
    public void setElementListener(ElementListener l) { this.elementListener = l; }

    public void setEditMode(boolean edit) {
        this.editMode = edit;
        if (!edit) selectItem(null, false);
        setBackgroundColor(Color.parseColor("#111216"));
        invalidate();
    }
    public boolean isEditMode() { return editMode; }
    public void setTool(int t) { this.tool = t; }
    public int getTool() { return tool; }

    public void setColor(int c) {
        this.color = c;
        if (selectedItem != null) {
            selectedItem.color = c;
            notifyModified();
            invalidate();
        }
    }
    public int getColor() { return color; }

    public void setStrokeWidth(float w) {
        this.strokeWidth = w;
        if (selectedItem != null && selectedItem.type != TOOL_TEXT) {
            selectedItem.size = w * 3.0f + 10f;
            notifyModified();
            invalidate();
        }
    }
    public float getStrokeWidth() { return strokeWidth; }

    public void updateSelectedText(String txt) {
        if (selectedItem != null && selectedItem.type == TOOL_TEXT) {
            selectedItem.text = txt;
            notifyModified();
            invalidate();
        }
    }

    public void updateSelectedFont(int fIdx) {
        textFontIdx = fIdx;
        if (selectedItem != null) {
            selectedItem.fontIdx = fIdx;
            notifyModified();
            invalidate();
        }
    }

    public void changeSelectedSize(float delta) {
        if (selectedItem != null) {
            selectedItem.size = Math.max(12f, Math.min(120f, selectedItem.size + delta));
            if (selectedItem.type == TOOL_TEXT) textSizePx = selectedItem.size;
            notifyModified();
            invalidate();
        }
    }

    public void deselectElement() {
        selectItem(null, false);
    }

    private void selectItem(AnnotItem it, boolean reqKb) {
        selectedItem = it;
        if (elementListener != null) elementListener.onElementSelected(it, reqKb);
        invalidate();
    }

    public void setZoom(float z) {
        this.zoom = Math.max(1.0f, Math.min(4.5f, z));
        if (zoom <= 1.02f) { panX = 0f; panY = 0f; }
        invalidate();
    }
    public float getZoom() { return zoom; }

    private Bitmap blurredBg;
    private Bitmap adjacentBlurredBg;

    private static Bitmap makeFrostedBg(Bitmap src) {
        if (src == null || src.isRecycled()) return null;
        try {
            int sw = 120;
            int sh = Math.max(80, Math.min(180, Math.round(120f * src.getHeight() / Math.max(1, src.getWidth()))));
            Bitmap tiny = Bitmap.createScaledBitmap(src, sw, sh, true);
            Bitmap b = AppleSheet.fastBlur(tiny, 3);
            if (tiny != b) tiny.recycle();
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    public void setPageBitmaps(Bitmap bg, Bitmap existingOverlay) {
        this.bgBitmap = bg;
        this.blurredBg = makeFrostedBg(bg);
        items.clear();
        selectItem(null, false);
        clearHistory();
        if (bg != null) {
            overlayBitmap = Bitmap.createBitmap(bg.getWidth(), bg.getHeight(), Bitmap.Config.ARGB_8888);
            overlayCanvas = new Canvas(overlayBitmap);
            if (existingOverlay != null && !existingOverlay.isRecycled()) {
                overlayCanvas.drawBitmap(existingOverlay, null,
                        new RectF(0, 0, bg.getWidth(), bg.getHeight()), bmpPaint);
            }
        }
        zoom = 1.0f;
        panX = 0f;
        panY = 0f;
        dragDir = 0;
        dragOffset = 0f;
        recycleAdjacent();
        invalidate();
    }

    private void recycleAdjacent() {
        adjacentBitmap = null;
        adjacentBlurredBg = null;
    }

    /** Returns flattened overlay (freehand strokes + live text/stamp items) for saving/exporting. */
    public Bitmap getOverlayBitmap() {
        if (overlayBitmap == null) return null;
        if (items.isEmpty()) return overlayBitmap;
        Bitmap flat = overlayBitmap.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(flat);
        for (AnnotItem it : items) drawItemOnCanvas(c, it);
        return flat;
    }

    public Bitmap captureScreenshot() {
        if (bgBitmap == null) return null;
        Bitmap out = bgBitmap.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(out);
        if (overlayBitmap != null) {
            c.drawBitmap(overlayBitmap, null, new RectF(0, 0, out.getWidth(), out.getHeight()), bmpPaint);
        }
        for (AnnotItem it : items) drawItemOnCanvas(c, it);
        return out;
    }

    private void pushUndo() {
        if (overlayBitmap == null) return;
        for (Bitmap b : redoStack) if (!b.isRecycled()) b.recycle();
        redoStack.clear();
        if (undoStack.size() >= 20) {
            Bitmap old = undoStack.remove(0);
            if (!old.isRecycled()) old.recycle();
        }
        undoStack.add(overlayBitmap.copy(Bitmap.Config.ARGB_8888, true));
    }

    private void clearHistory() {
        for (Bitmap b : undoStack) if (!b.isRecycled()) b.recycle();
        for (Bitmap b : redoStack) if (!b.isRecycled()) b.recycle();
        undoStack.clear();
        redoStack.clear();
    }

    public void undo() {
        if (!items.isEmpty() && undoStack.isEmpty()) {
            items.remove(items.size() - 1);
            selectItem(null, false);
            notifyModified();
            invalidate();
            return;
        }
        if (undoStack.isEmpty() || overlayBitmap == null) return;
        redoStack.add(overlayBitmap.copy(Bitmap.Config.ARGB_8888, true));
        Bitmap prev = undoStack.remove(undoStack.size() - 1);
        overlayBitmap.eraseColor(Color.TRANSPARENT);
        overlayCanvas.drawBitmap(prev, 0, 0, null);
        prev.recycle();
        notifyModified();
        invalidate();
    }

    public void redo() {
        if (redoStack.isEmpty() || overlayBitmap == null) return;
        undoStack.add(overlayBitmap.copy(Bitmap.Config.ARGB_8888, true));
        Bitmap next = redoStack.remove(redoStack.size() - 1);
        overlayBitmap.eraseColor(Color.TRANSPARENT);
        overlayCanvas.drawBitmap(next, 0, 0, null);
        next.recycle();
        notifyModified();
        invalidate();
    }

    public void clearOverlay() {
        if (overlayBitmap == null) return;
        pushUndo();
        overlayBitmap.eraseColor(Color.TRANSPARENT);
        items.clear();
        selectItem(null, false);
        notifyModified();
        invalidate();
    }

    private void notifyModified() {
        if (onModifiedListener != null) onModifiedListener.run();
    }

    private void computeFitRect(Bitmap bmp, RectF out, float z, float px, float py) {
        if (bmp == null || getWidth() == 0 || getHeight() == 0) return;
        float vw = getWidth(), vh = getHeight();
        float bw = bmp.getWidth(), bh = bmp.getHeight();
        float pad = editMode ? 16f : 0f;
        float baseScale = Math.min((vw - pad) / bw, (vh - pad) / bh);
        float dw = bw * baseScale * z;
        float dh = bh * baseScale * z;
        float left = (vw - dw) / 2f + px;
        float top = (vh - dh) / 2f + py;
        out.set(left, top, left + dw, top + dh);
    }

    private void computeDstRect() { computeFitRect(bgBitmap, dstRect, zoom, panX, panY); }
    private float toBmpX(float vx) { return (vx - dstRect.left) * (bgBitmap.getWidth() / Math.max(1f, dstRect.width())); }
    private float toBmpY(float vy) { return (vy - dstRect.top) * (bgBitmap.getHeight() / Math.max(1f, dstRect.height())); }
    private float toViewX(float bx) { return dstRect.left + bx * (dstRect.width() / Math.max(1f, bgBitmap.getWidth())); }
    private float toViewY(float by) { return dstRect.top + by * (dstRect.height() / Math.max(1f, bgBitmap.getHeight())); }

    private Typeface fontFor(int fIdx) {
        if (fIdx == 1) return Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
        if (fIdx == 2) return Typeface.create(Typeface.SERIF, Typeface.ITALIC);
        if (fIdx == 3) return Typeface.SERIF;
        return Typeface.SANS_SERIF;
    }

    private void drawItemOnCanvas(Canvas c, AnnotItem it) {
        if (it.type == TOOL_TEXT) {
            String show = (it.text == null || it.text.isEmpty()) ? (it == selectedItem ? "|" : "") : it.text;
            if (show.isEmpty()) return;
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(it.color);
            tp.setTextSize(it.size);
            tp.setTypeface(fontFor(it.fontIdx));
            c.drawText(show, it.x, it.y, tp);
        } else {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(it.color);
            p.setStrokeWidth(Math.max(2.5f, it.size * 0.22f));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            float r = it.size;
            if (it.type == TOOL_CHECK) {
                Path path = new Path();
                path.moveTo(it.x - r * 0.7f, it.y);
                path.lineTo(it.x - r * 0.15f, it.y + r * 0.65f);
                path.lineTo(it.x + r * 0.85f, it.y - r * 0.65f);
                c.drawPath(path, p);
            } else if (it.type == TOOL_CROSS) {
                c.drawLine(it.x - r * 0.6f, it.y - r * 0.6f, it.x + r * 0.6f, it.y + r * 0.6f, p);
                c.drawLine(it.x + r * 0.6f, it.y - r * 0.6f, it.x - r * 0.6f, it.y + r * 0.6f, p);
            } else if (it.type == TOOL_CIRCLE) {
                c.drawCircle(it.x, it.y, r, p);
            }
        }
    }

    private void computeItemViewBounds(AnnotItem it, RectF out) {
        float scale = dstRect.width() / Math.max(1f, bgBitmap.getWidth());
        float pad = 34f;
        float minW = 148f;
        float minH = 92f;
        if (it.type == TOOL_TEXT) {
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setTextSize(it.size);
            tp.setTypeface(fontFor(it.fontIdx));
            String s = (it.text == null || it.text.isEmpty()) ? "Текст" : it.text;
            float tw = tp.measureText(s) * scale;
            float th = it.size * 1.2f * scale;
            float cx = toViewX(it.x) + tw * 0.5f;
            float cy = toViewY(it.y) - th * 0.42f;
            float halfW = Math.max(minW * 0.5f, tw * 0.5f + pad);
            float halfH = Math.max(minH * 0.5f, th * 0.5f + pad);
            out.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH);
        } else {
            float vx = toViewX(it.x);
            float vy = toViewY(it.y);
            float halfW = Math.max(minW * 0.5f, it.size * scale + pad);
            float halfH = Math.max(minH * 0.5f, it.size * scale + pad);
            out.set(vx - halfW, vy - halfH, vx + halfW, vy + halfH);
        }
    }

    private void drawFrostedBackdrop(Canvas canvas, Bitmap blurBmp) {
        int w = getWidth(), h = getHeight();
        if (blurBmp != null && !blurBmp.isRecycled()) {
            canvas.drawBitmap(blurBmp, null, new RectF(0, 0, w, h), bmpPaint);
            canvas.drawColor(Color.argb(95, 10, 12, 18));
        } else {
            canvas.drawColor(Color.parseColor("#111216"));
        }
    }

    private boolean bookmarked = false;

    public void setBookmarked(boolean b) {
        if (this.bookmarked != b) {
            this.bookmarked = b;
            invalidate();
        }
    }

    private void drawCurrentComposite(Canvas canvas) {
        drawFrostedBackdrop(canvas, blurredBg);
        canvas.drawBitmap(bgBitmap, null, dstRect, bmpPaint);
        if (overlayBitmap != null) {
            canvas.drawBitmap(overlayBitmap, null, dstRect, bmpPaint);
        }
        if (!items.isEmpty()) {
            canvas.save();
            float scale = dstRect.width() / Math.max(1f, bgBitmap.getWidth());
            canvas.translate(dstRect.left, dstRect.top);
            canvas.scale(scale, scale);
            for (AnnotItem it : items) drawItemOnCanvas(canvas, it);
            canvas.restore();
        }
        if (bookmarked) {
            float d = getResources().getDisplayMetrics().density;
            float rw = 24f * d;
            float rh = 42f * d;
            float rx = getWidth() - 18f * d - rw;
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

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bgBitmap == null) return;
        computeDstRect();

        if (!editMode && dragDir != 0 && dragOffset > 0f && adjacentBitmap != null) {
            int w = getWidth(), h = getHeight();
            computeFitRect(adjacentBitmap, adjRect, 1.0f, 0f, 0f);
            int paperBack = Color.parseColor("#E8E6E1");
            if (dragDir > 0) {
                curlHelper.drawCurl(canvas, w, h, 1, dragOffset, curTouchY, paperBack,
                        c -> { drawFrostedBackdrop(c, adjacentBlurredBg != null ? adjacentBlurredBg : blurredBg); c.drawBitmap(adjacentBitmap, null, adjRect, bmpPaint); },
                        c -> drawCurrentComposite(c));
            } else {
                curlHelper.drawCurl(canvas, w, h, -1, dragOffset, curTouchY, paperBack,
                        c -> drawCurrentComposite(c),
                        c -> { drawFrostedBackdrop(c, adjacentBlurredBg != null ? adjacentBlurredBg : blurredBg); c.drawBitmap(adjacentBitmap, null, adjRect, bmpPaint); });
            }
            return;
        }

        drawCurrentComposite(canvas);

        // Draw selection frame + larger crisp Move (✥), Edit (✎), Delete (✕) handles
        if (editMode && selectedItem != null) {
            computeItemViewBounds(selectedItem, selViewRect);
            canvas.drawRoundRect(selViewRect, 12f, 12f, selBoxPaint);

            float hr = 30f;
            handleTxtPaint.setTextSize(32f);
            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(Color.WHITE);
            ring.setStrokeWidth(3f);

            // Top-left: Delete (✕)
            handleBgPaint.setColor(Color.parseColor("#FF453A"));
            canvas.drawCircle(selViewRect.left, selViewRect.top, hr, handleBgPaint);
            canvas.drawCircle(selViewRect.left, selViewRect.top, hr, ring);
            canvas.drawText("✕", selViewRect.left, selViewRect.top + 11f, handleTxtPaint);

            // Top-right: Edit (✎)
            handleBgPaint.setColor(Color.parseColor("#0A84FF"));
            canvas.drawCircle(selViewRect.right, selViewRect.top, hr, handleBgPaint);
            canvas.drawCircle(selViewRect.right, selViewRect.top, hr, ring);
            canvas.drawText("✎", selViewRect.right, selViewRect.top + 11f, handleTxtPaint);

            // Bottom-right: Move (✥)
            handleBgPaint.setColor(Color.parseColor("#16A34A"));
            canvas.drawCircle(selViewRect.right, selViewRect.bottom, hr, handleBgPaint);
            canvas.drawCircle(selViewRect.right, selViewRect.bottom, hr, ring);
            canvas.drawText("✥", selViewRect.right, selViewRect.bottom + 11f, handleTxtPaint);
        }

        if (editMode && draggingShape) {
            previewPaint.setColor(color);
            previewPaint.setStrokeWidth(Math.max(2f, strokeWidth * (dstRect.width() / Math.max(1f, bgBitmap.getWidth()))));
            float sx = toViewX(startBmpX), sy = toViewY(startBmpY);
            float ex = toViewX(curBmpX), ey = toViewY(curBmpY);
            if (tool == TOOL_LINE) canvas.drawLine(sx, sy, ex, ey, previewPaint);
            else if (tool == TOOL_RECT) canvas.drawRect(Math.min(sx, ex), Math.min(sy, ey), Math.max(sx, ex), Math.max(sy, ey), previewPaint);
        }
    }

    public void flipPageAnimated(int dir) {
        if (pageListener == null || !pageListener.canFlip(dir)) return;
        if (turnAnim != null && turnAnim.isRunning()) turnAnim.cancel();
        recycleAdjacent();
        adjacentBitmap = pageListener.getAdjacentPageBitmap(dir);
        if (adjacentBitmap == null) {
            pageListener.onFlipCompleted(dir);
            return;
        }
        adjacentBlurredBg = makeFrostedBg(adjacentBitmap);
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
        final int finalDir = dragDir;
        turnAnim = ValueAnimator.ofFloat(start, end);
        turnAnim.setDuration(dur);
        turnAnim.setInterpolator(new DecelerateInterpolator());
        turnAnim.addUpdateListener(a -> { dragOffset = (Float) a.getAnimatedValue(); invalidate(); });
        turnAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                dragDir = 0; dragOffset = 0f;
                recycleAdjacent();
                if (complete && pageListener != null) pageListener.onFlipCompleted(finalDir);
                else invalidate();
            }
        });
        turnAnim.start();
    }

    private boolean hitCircle(float x, float y, float cx, float cy, float r) {
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bgBitmap == null || overlayCanvas == null) return false;
        scaleDetector.onTouchEvent(e);
        computeDstRect();

        int masked = e.getActionMasked();
        if (e.getPointerCount() >= 2) {
            float mx = (e.getX(0) + e.getX(1)) / 2f;
            float my = (e.getY(0) + e.getY(1)) / 2f;
            if (!twoFingerMode || masked == MotionEvent.ACTION_POINTER_DOWN) {
                if (currentPath != null) { currentPath = null; undo(); }
                draggingShape = false; draggingItem = false; draggingPage = false;
                dragDir = 0; dragOffset = 0f;
                twoFingerMode = true;
                lastMidX = mx; lastMidY = my;
            } else if (masked == MotionEvent.ACTION_MOVE) {
                panX += (mx - lastMidX); panY += (my - lastMidY);
                lastMidX = mx; lastMidY = my;
                invalidate();
            }
            return true;
        }
        if (twoFingerMode) {
            if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) twoFingerMode = false;
            return true;
        }

        float vx = e.getX(), vy = e.getY();

        // --- READING MODE ---
        if (!editMode) {
            if (masked == MotionEvent.ACTION_DOWN) {
                if (turnAnim != null && turnAnim.isRunning()) turnAnim.cancel();
                downX = vx; downY = vy; curTouchY = vy;
                lastTouchX = vx; lastTouchY = vy;
                draggingPage = false; dragDir = 0; dragOffset = 0f;
                if (velTracker != null) velTracker.recycle();
                velTracker = VelocityTracker.obtain();
                velTracker.addMovement(e);
                return true;
            } else if (masked == MotionEvent.ACTION_MOVE) {
                if (velTracker != null) velTracker.addMovement(e);
                curTouchY = vy;
                if (zoom > 1.05f) {
                    panX += (vx - lastTouchX); panY += (vy - lastTouchY);
                    lastTouchX = vx; lastTouchY = vy;
                    invalidate();
                    return true;
                }
                float dx = vx - downX;
                if (!draggingPage && Math.abs(dx) > 12 && pageListener != null) {
                    int wantDir = dx < 0 ? 1 : -1;
                    if (pageListener.canFlip(wantDir)) {
                        draggingPage = true; dragDir = wantDir;
                        recycleAdjacent();
                        adjacentBitmap = pageListener.getAdjacentPageBitmap(wantDir);
                        adjacentBlurredBg = makeFrostedBg(adjacentBitmap);
                    }
                }
                if (draggingPage) {
                    float w = getWidth();
                    dragOffset = dragDir > 0 ? Math.max(0f, Math.min(w, -dx)) : Math.max(0f, Math.min(w, dx));
                    invalidate();
                }
                return true;
            } else if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
                float vxVel = 0f;
                if (velTracker != null) {
                    velTracker.addMovement(e);
                    velTracker.computeCurrentVelocity(1000);
                    vxVel = velTracker.getXVelocity();
                    velTracker.recycle(); velTracker = null;
                }
                if (draggingPage) {
                    draggingPage = false;
                    boolean fastFlick = (dragDir > 0 && vxVel < -500f) || (dragDir < 0 && vxVel > 500f);
                    boolean pastThreshold = dragOffset > getWidth() * 0.22f;
                    animateTurn(fastFlick || pastThreshold);
                    return true;
                }
                float dx = vx - downX, dy = vy - downY;
                if (Math.abs(dx) < 20 && Math.abs(dy) < 20 && pageListener != null) {
                    float w = getWidth();
                    if (zoom <= 1.05f && vx < w * 0.22f && pageListener.canFlip(-1)) flipPageAnimated(-1);
                    else if (zoom <= 1.05f && vx > w * 0.78f && pageListener.canFlip(1)) flipPageAnimated(1);
                    else pageListener.onToggleHud();
                }
                return true;
            }
            return true;
        }

        // --- EDIT MODE ---
        float bx = toBmpX(vx), by = toBmpY(vy);

        if (masked == MotionEvent.ACTION_DOWN) {
            // 1. Check handles on currently selected item (generous 46px hit radius)
            if (selectedItem != null) {
                computeItemViewBounds(selectedItem, selViewRect);
                if (hitCircle(vx, vy, selViewRect.left, selViewRect.top, 46f)) {
                    items.remove(selectedItem);
                    selectItem(null, false);
                    notifyModified();
                    return true;
                }
                if (hitCircle(vx, vy, selViewRect.right, selViewRect.top, 46f)) {
                    selectItem(selectedItem, true);
                    return true;
                }
                if (hitCircle(vx, vy, selViewRect.right, selViewRect.bottom, 48f) || selViewRect.contains(vx, vy)) {
                    draggingItem = true;
                    dragItemOffX = bx - selectedItem.x;
                    dragItemOffY = by - selectedItem.y;
                    return true;
                }
            }

            // 2. Check if tapping any existing live item to select/move it
            for (int i = items.size() - 1; i >= 0; i--) {
                AnnotItem it = items.get(i);
                RectF r = new RectF();
                computeItemViewBounds(it, r);
                if (r.contains(vx, vy)) {
                    selectItem(it, false);
                    draggingItem = true;
                    dragItemOffX = bx - it.x;
                    dragItemOffY = by - it.y;
                    return true;
                }
            }

            // Deselect if tapped outside
            if (selectedItem != null) selectItem(null, false);

            if (tool == TOOL_PAN) {
                lastTouchX = vx; lastTouchY = vy;
                return true;
            }
            if (tool == TOOL_TEXT) {
                AnnotItem it = new AnnotItem();
                it.type = TOOL_TEXT;
                it.x = bx; it.y = by;
                it.text = "";
                it.color = color;
                it.size = textSizePx;
                it.fontIdx = textFontIdx;
                items.add(it);
                selectItem(it, true);
                notifyModified();
                return true;
            }
            if (tool == TOOL_CHECK || tool == TOOL_CROSS || tool == TOOL_CIRCLE) {
                AnnotItem it = new AnnotItem();
                it.type = tool;
                it.x = bx; it.y = by;
                it.color = color;
                it.size = strokeWidth * 3.0f + 10f;
                items.add(it);
                selectItem(it, false);
                notifyModified();
                return true;
            }
            if (tool == TOOL_LINE || tool == TOOL_RECT) {
                startBmpX = bx; startBmpY = by;
                curBmpX = bx; curBmpY = by;
                draggingShape = true;
                invalidate();
                return true;
            }
            pushUndo();
            currentPath = new Path();
            currentPath.moveTo(bx, by);
            lastTouchX = bx; lastTouchY = by;
            return true;
        } else if (masked == MotionEvent.ACTION_MOVE) {
            if (draggingItem && selectedItem != null) {
                selectedItem.x = bx - dragItemOffX;
                selectedItem.y = by - dragItemOffY;
                invalidate();
                return true;
            }
            if (tool == TOOL_PAN) {
                panX += (vx - lastTouchX); panY += (vy - lastTouchY);
                lastTouchX = vx; lastTouchY = vy;
                invalidate();
                return true;
            }
            if (draggingShape) {
                curBmpX = bx; curBmpY = by;
                invalidate();
                return true;
            }
            if (currentPath != null) {
                applyPaintForTool();
                overlayCanvas.drawLine(lastTouchX, lastTouchY, bx, by, drawPaint);
                lastTouchX = bx; lastTouchY = by;
                postInvalidateOnAnimation();
                return true;
            }
        } else if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
            if (draggingItem) {
                draggingItem = false;
                notifyModified();
                return true;
            }
            if (draggingShape) {
                draggingShape = false;
                pushUndo();
                applyPaintForTool();
                if (tool == TOOL_LINE) overlayCanvas.drawLine(startBmpX, startBmpY, bx, by, drawPaint);
                else if (tool == TOOL_RECT) overlayCanvas.drawRect(Math.min(startBmpX, bx), Math.min(startBmpY, by), Math.max(startBmpX, bx), Math.max(syOrStart(startBmpY, by), Math.max(startBmpY, by)), drawPaint);
                notifyModified();
                postInvalidateOnAnimation();
                return true;
            }
            if (currentPath != null) {
                applyPaintForTool();
                overlayCanvas.drawLine(lastTouchX, lastTouchY, bx, by, drawPaint);
                currentPath = null;
                notifyModified();
                postInvalidateOnAnimation();
                return true;
            }
        }
        return true;
    }

    private float syOrStart(float a, float b) { return Math.max(a, b); }

    private void applyPaintForTool() {
        drawPaint.setXfermode(null);
        drawPaint.setAlpha(255);
        if (tool == TOOL_ERASER) {
            drawPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            drawPaint.setStrokeWidth(strokeWidth * 5f);
        } else if (tool == TOOL_HIGHLIGHT) {
            drawPaint.setColor(color);
            drawPaint.setAlpha(72);
            drawPaint.setStrokeWidth(strokeWidth * 5f);
        } else if (tool == TOOL_PENCIL) {
            drawPaint.setColor(color);
            drawPaint.setAlpha(215);
            drawPaint.setStrokeWidth(Math.max(1.5f, strokeWidth * 0.55f));
        } else {
            drawPaint.setColor(color);
            drawPaint.setStrokeWidth(strokeWidth);
        }
    }
}
