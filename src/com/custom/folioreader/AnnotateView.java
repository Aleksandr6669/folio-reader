package com.custom.folioreader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;

import java.util.ArrayList;
import java.util.List;

public class AnnotateView extends View {
    public static final int TOOL_PAN = 0;
    public static final int TOOL_PEN = 1;       // Smooth fountain/cursive pen
    public static final int TOOL_PENCIL = 2;    // Fine sharp pencil
    public static final int TOOL_HIGHLIGHT = 3; // Semi-transparent marker
    public static final int TOOL_TEXT = 4;      // Typed text
    public static final int TOOL_CHECK = 5;     // ✓ Checkmark stamp
    public static final int TOOL_CROSS = 6;     // ✕ Cross stamp
    public static final int TOOL_CIRCLE = 7;    // ○ Circle stamp
    public static final int TOOL_LINE = 8;      // Straight underline / line
    public static final int TOOL_RECT = 9;      // Rectangle box
    public static final int TOOL_ERASER = 10;   // Eraser

    public interface PageListener {
        void onToggleHud();
        boolean canFlip(int dir);
        Bitmap getAdjacentPageBitmap(int dir);
        void onFlipCompleted(int dir);
    }

    private Bitmap bgBitmap;
    private Bitmap overlayBitmap;
    private Canvas overlayCanvas;
    private final List<Bitmap> undoStack = new ArrayList<>();
    private final List<Bitmap> redoStack = new ArrayList<>();

    private boolean editMode = false;
    private int tool = TOOL_PEN;
    private int color = Color.parseColor("#1D4ED8");
    private float strokeWidth = 3.0f;
    private float textSizePx = 28f;
    private int textFontIdx = 0;
    private float zoom = 1.0f;
    private float panX = 0f, panY = 0f;

    private float startBmpX, startBmpY, curBmpX, curBmpY;
    private float lastTouchX, lastTouchY;
    private float lastMidX, lastMidY;
    private boolean twoFingerMode = false;
    private boolean draggingShape = false;
    private Path currentPath;

    // Interactive finger-tracking page turn state (Reading Mode)
    private float downX, downY;
    private boolean draggingPage = false;
    private int dragDir = 0;
    private float dragOffset = 0f;
    private Bitmap adjacentBitmap;
    private ValueAnimator turnAnim;
    private VelocityTracker velTracker;

    private final ScaleGestureDetector scaleDetector;
    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint previewPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint shadowPaint = new Paint();
    private final Paint edgePaint = new Paint();
    private final RectF dstRect = new RectF();
    private final RectF adjRect = new RectF();
    private Runnable onModifiedListener;
    private PageListener pageListener;

    public AnnotateView(Context ctx) {
        super(ctx);
        setBackgroundColor(Color.parseColor("#111216"));
        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);
        previewPaint.setStyle(Paint.Style.STROKE);
        previewPaint.setStrokeCap(Paint.Cap.ROUND);
        previewPaint.setStrokeJoin(Paint.Join.ROUND);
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
    public void setEditMode(boolean edit) {
        this.editMode = edit;
        setBackgroundColor(edit ? Color.parseColor("#E5E5EA") : Color.parseColor("#111216"));
        invalidate();
    }
    public boolean isEditMode() { return editMode; }
    public void setTool(int t) { this.tool = t; }
    public int getTool() { return tool; }
    public void setColor(int c) { this.color = c; }
    public int getColor() { return color; }
    public void setStrokeWidth(float w) { this.strokeWidth = w; }
    public float getStrokeWidth() { return strokeWidth; }
    public void setZoom(float z) {
        this.zoom = Math.max(1.0f, Math.min(4.5f, z));
        if (zoom <= 1.02f) { panX = 0f; panY = 0f; }
        invalidate();
    }
    public float getZoom() { return zoom; }

    public void setPageBitmaps(Bitmap bg, Bitmap existingOverlay) {
        if (this.bgBitmap != null && !this.bgBitmap.isRecycled()) this.bgBitmap.recycle();
        this.bgBitmap = bg;
        clearHistory();
        if (bg != null) {
            overlayBitmap = Bitmap.createBitmap(bg.getWidth(), bg.getHeight(), Bitmap.Config.ARGB_8888);
            overlayCanvas = new Canvas(overlayBitmap);
            if (existingOverlay != null) {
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
        if (adjacentBitmap != null && !adjacentBitmap.isRecycled()) {
            adjacentBitmap.recycle();
        }
        adjacentBitmap = null;
    }

    public Bitmap getOverlayBitmap() { return overlayBitmap; }

    public Bitmap captureScreenshot() {
        if (bgBitmap == null) return null;
        Bitmap out = bgBitmap.copy(Bitmap.Config.ARGB_8888, true);
        if (overlayBitmap != null) {
            Canvas c = new Canvas(out);
            c.drawBitmap(overlayBitmap, null, new RectF(0, 0, out.getWidth(), out.getHeight()), bmpPaint);
        }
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

    private void computeDstRect() {
        computeFitRect(bgBitmap, dstRect, zoom, panX, panY);
    }

    private float toBmpX(float vx) {
        return (vx - dstRect.left) * (bgBitmap.getWidth() / Math.max(1f, dstRect.width()));
    }
    private float toBmpY(float vy) {
        return (vy - dstRect.top) * (bgBitmap.getHeight() / Math.max(1f, dstRect.height()));
    }
    private float toViewX(float bx) {
        return dstRect.left + bx * (dstRect.width() / Math.max(1f, bgBitmap.getWidth()));
    }
    private float toViewY(float by) {
        return dstRect.top + by * (dstRect.height() / Math.max(1f, bgBitmap.getHeight()));
    }

    private void drawCurrentComposite(Canvas canvas) {
        canvas.drawBitmap(bgBitmap, null, dstRect, bmpPaint);
        if (overlayBitmap != null) {
            canvas.drawBitmap(overlayBitmap, null, dstRect, bmpPaint);
        }
    }

    private void drawCurlShadow(Canvas canvas, float edgeX, int h) {
        float shadowW = Math.max(24f, getWidth() * 0.055f);
        shadowPaint.setShader(new LinearGradient(
                edgeX, 0, edgeX + shadowW, 0,
                Color.argb(130, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawRect(edgeX, 0, edgeX + shadowW, h, shadowPaint);

        float curlW = Math.max(12f, getWidth() * 0.025f);
        edgePaint.setShader(new LinearGradient(
                edgeX - curlW, 0, edgeX, 0,
                Color.TRANSPARENT, Color.argb(45, 0, 0, 0), Shader.TileMode.CLAMP));
        canvas.drawRect(edgeX - curlW, 0, edgeX, h, edgePaint);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bgBitmap == null) return;
        computeDstRect();

        if (!editMode && dragDir != 0 && dragOffset > 0f && adjacentBitmap != null) {
            int w = getWidth(), h = getHeight();
            computeFitRect(adjacentBitmap, adjRect, 1.0f, 0f, 0f);
            float progress = Math.max(0f, Math.min(1f, dragOffset / Math.max(1, w)));

            if (dragDir > 0) {
                float edgeX = w - dragOffset;
                canvas.drawBitmap(adjacentBitmap, null, adjRect, bmpPaint);
                Paint dim = new Paint();
                dim.setColor(Color.argb(Math.round(70 * (1f - progress)), 0, 0, 0));
                canvas.drawRect(Math.max(0, edgeX), 0, w, h, dim);

                canvas.save();
                canvas.clipRect(0, 0, edgeX, h);
                canvas.translate(-dragOffset * 0.25f, 0);
                canvas.drawColor(Color.parseColor("#111216"));
                drawCurrentComposite(canvas);
                canvas.restore();

                drawCurlShadow(canvas, edgeX, h);
            } else {
                float edgeX = dragOffset;
                drawCurrentComposite(canvas);
                Paint dim = new Paint();
                dim.setColor(Color.argb(Math.round(70 * progress), 0, 0, 0));
                canvas.drawRect(Math.max(0, edgeX), 0, w, h, dim);

                canvas.save();
                canvas.clipRect(0, 0, edgeX, h);
                canvas.translate(-(w - edgeX) * 0.25f, 0);
                canvas.drawColor(Color.parseColor("#111216"));
                canvas.drawBitmap(adjacentBitmap, null, adjRect, bmpPaint);
                canvas.restore();

                drawCurlShadow(canvas, edgeX, h);
            }
            return;
        }

        drawCurrentComposite(canvas);

        if (editMode && draggingShape) {
            previewPaint.setColor(color);
            previewPaint.setStrokeWidth(Math.max(2f, strokeWidth * (dstRect.width() / Math.max(1f, bgBitmap.getWidth()))));
            float sx = toViewX(startBmpX), sy = toViewY(startBmpY);
            float ex = toViewX(curBmpX), ey = toViewY(curBmpY);
            if (tool == TOOL_LINE) {
                canvas.drawLine(sx, sy, ex, ey, previewPaint);
            } else if (tool == TOOL_RECT) {
                canvas.drawRect(Math.min(sx, ex), Math.min(sy, ey), Math.max(sx, ex), Math.max(sy, ey), previewPaint);
            }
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
        dragDir = dir;
        dragOffset = 0f;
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
        turnAnim.addUpdateListener(a -> {
            dragOffset = (Float) a.getAnimatedValue();
            invalidate();
        });
        turnAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                dragDir = 0;
                dragOffset = 0f;
                recycleAdjacent();
                if (complete && pageListener != null) {
                    pageListener.onFlipCompleted(finalDir);
                } else {
                    invalidate();
                }
            }
        });
        turnAnim.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bgBitmap == null || overlayCanvas == null) return false;
        scaleDetector.onTouchEvent(e);
        computeDstRect();

        int masked = e.getActionMasked();
        // Two fingers ALWAYS pan & zoom in ANY mode!
        if (e.getPointerCount() >= 2) {
            float mx = (e.getX(0) + e.getX(1)) / 2f;
            float my = (e.getY(0) + e.getY(1)) / 2f;
            if (!twoFingerMode || masked == MotionEvent.ACTION_POINTER_DOWN) {
                if (currentPath != null) {
                    currentPath = null;
                    undo();
                }
                draggingShape = false;
                draggingPage = false;
                dragDir = 0;
                dragOffset = 0f;
                twoFingerMode = true;
                lastMidX = mx;
                lastMidY = my;
            } else if (masked == MotionEvent.ACTION_MOVE) {
                panX += (mx - lastMidX);
                panY += (my - lastMidY);
                lastMidX = mx;
                lastMidY = my;
                invalidate();
            }
            return true;
        }
        if (twoFingerMode) {
            if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
                twoFingerMode = false;
            }
            return true;
        }

        // --- READING MODE (fullscreen book / photo flip + HUD toggle) ---
        if (!editMode) {
            float vx = e.getX(), vy = e.getY();
            if (masked == MotionEvent.ACTION_DOWN) {
                if (turnAnim != null && turnAnim.isRunning()) turnAnim.cancel();
                downX = vx; downY = vy;
                lastTouchX = vx; lastTouchY = vy;
                draggingPage = false;
                dragDir = 0;
                dragOffset = 0f;
                if (velTracker != null) velTracker.recycle();
                velTracker = VelocityTracker.obtain();
                velTracker.addMovement(e);
                return true;
            } else if (masked == MotionEvent.ACTION_MOVE) {
                if (velTracker != null) velTracker.addMovement(e);
                if (zoom > 1.05f) {
                    panX += (vx - lastTouchX);
                    panY += (vy - lastTouchY);
                    lastTouchX = vx; lastTouchY = vy;
                    invalidate();
                    return true;
                }
                float dx = vx - downX;
                float dy = vy - downY;
                if (!draggingPage && Math.abs(dx) > 14 && Math.abs(dx) > Math.abs(dy) && pageListener != null) {
                    int wantDir = dx < 0 ? 1 : -1;
                    if (pageListener.canFlip(wantDir)) {
                        draggingPage = true;
                        dragDir = wantDir;
                        recycleAdjacent();
                        adjacentBitmap = pageListener.getAdjacentPageBitmap(wantDir);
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
                    velTracker.recycle();
                    velTracker = null;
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
                    if (zoom <= 1.05f && vx < w * 0.22f && pageListener.canFlip(-1)) {
                        flipPageAnimated(-1);
                    } else if (zoom <= 1.05f && vx > w * 0.78f && pageListener.canFlip(1)) {
                        flipPageAnimated(1);
                    } else {
                        pageListener.onToggleHud();
                    }
                }
                return true;
            }
            return true;
        }

        // --- EDIT MODE (stylus & markup tools) ---
        float vx = e.getX(), vy = e.getY();
        if (tool == TOOL_PAN) {
            if (masked == MotionEvent.ACTION_DOWN) {
                lastTouchX = vx; lastTouchY = vy;
            } else if (masked == MotionEvent.ACTION_MOVE) {
                panX += (vx - lastTouchX);
                panY += (vy - lastTouchY);
                lastTouchX = vx; lastTouchY = vy;
                invalidate();
            }
            return true;
        }

        float bx = toBmpX(vx), by = toBmpY(vy);
        if (masked == MotionEvent.ACTION_DOWN) {
            if (tool == TOOL_TEXT) {
                promptAndDrawText(bx, by);
                return true;
            }
            if (tool == TOOL_CHECK || tool == TOOL_CROSS || tool == TOOL_CIRCLE) {
                pushUndo();
                drawStamp(bx, by);
                notifyModified();
                invalidate();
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
            if (draggingShape) {
                curBmpX = bx; curBmpY = by;
                invalidate();
                return true;
            }
            if (currentPath != null) {
                currentPath.quadTo(lastTouchX, lastTouchY, (bx + lastTouchX) / 2f, (by + lastTouchY) / 2f);
                lastTouchX = bx; lastTouchY = by;
                applyPaintForTool();
                overlayCanvas.drawPath(currentPath, drawPaint);
                invalidate();
                return true;
            }
        } else if (masked == MotionEvent.ACTION_UP) {
            if (draggingShape) {
                draggingShape = false;
                pushUndo();
                applyPaintForTool();
                if (tool == TOOL_LINE) {
                    overlayCanvas.drawLine(startBmpX, startBmpY, bx, by, drawPaint);
                } else if (tool == TOOL_RECT) {
                    overlayCanvas.drawRect(Math.min(startBmpX, bx), Math.min(startBmpY, by),
                            Math.max(startBmpX, bx), Math.max(startBmpY, by), drawPaint);
                }
                notifyModified();
                invalidate();
                return true;
            }
            if (currentPath != null) {
                currentPath.lineTo(bx, by);
                applyPaintForTool();
                overlayCanvas.drawPath(currentPath, drawPaint);
                currentPath = null;
                notifyModified();
                invalidate();
                return true;
            }
        }
        return true;
    }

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

    private void drawStamp(float x, float y) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color);
        p.setStrokeWidth(Math.max(2.2f, strokeWidth * 1.15f));
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        float r = strokeWidth * 3.0f + 8f;
        if (tool == TOOL_CHECK) {
            Path path = new Path();
            path.moveTo(x - r * 0.7f, y);
            path.lineTo(x - r * 0.15f, y + r * 0.65f);
            path.lineTo(x + r * 0.85f, y - r * 0.65f);
            overlayCanvas.drawPath(path, p);
        } else if (tool == TOOL_CROSS) {
            overlayCanvas.drawLine(x - r * 0.6f, y - r * 0.6f, x + r * 0.6f, y + r * 0.6f, p);
            overlayCanvas.drawLine(x + r * 0.6f, y - r * 0.6f, x - r * 0.6f, y + r * 0.6f, p);
        } else if (tool == TOOL_CIRCLE) {
            overlayCanvas.drawCircle(x, y, r, p);
        }
    }

    private void promptAndDrawText(float x, float y) {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 20, 40, 10);

        EditText input = new EditText(getContext());
        input.setHint("Введите текст или ответ...");
        box.addView(input);

        Spinner spFont = new Spinner(getContext());
        String[] fontNames = {"Обычный (Sans)", "Жирный (Bold)", "Прописной / Курсив", "Книжный (Serif)"};
        spFont.setAdapter(new ArrayAdapter<>(getContext(), android.R.layout.simple_spinner_dropdown_item, fontNames));
        spFont.setSelection(textFontIdx);
        box.addView(spFont);

        Spinner spSize = new Spinner(getContext());
        String[] sizeNames = {"Размер: 18 (очень мелкий)", "Размер: 24 (мелкий)", "Размер: 32 (средний)", "Размер: 44 (крупный)", "Размер: 60 (очень крупный)"};
        float[] sizeVals = {18f, 24f, 32f, 44f, 60f};
        spSize.setAdapter(new ArrayAdapter<>(getContext(), android.R.layout.simple_spinner_dropdown_item, sizeNames));
        int curSzIdx = 1;
        for (int i = 0; i < sizeVals.length; i++) if (Math.abs(sizeVals[i] - textSizePx) < 4f) curSzIdx = i;
        spSize.setSelection(curSzIdx);
        box.addView(spSize);

        new AlertDialog.Builder(getContext())
                .setTitle("Вставить текст")
                .setView(box)
                .setPositiveButton("Вставить", (d, w) -> {
                    String txt = input.getText().toString().trim();
                    if (!txt.isEmpty()) {
                        textFontIdx = spFont.getSelectedItemPosition();
                        textSizePx = sizeVals[spSize.getSelectedItemPosition()];
                        pushUndo();
                        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
                        tp.setColor(color);
                        tp.setTextSize(textSizePx);
                        if (textFontIdx == 1) tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
                        else if (textFontIdx == 2) tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.ITALIC));
                        else if (textFontIdx == 3) tp.setTypeface(Typeface.SERIF);
                        else tp.setTypeface(Typeface.SANS_SERIF);
                        overlayCanvas.drawText(txt, x, y, tp);
                        notifyModified();
                        invalidate();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }
}
