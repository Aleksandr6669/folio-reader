package com.custom.folioreader;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.List;

public class AnnotateView extends View {
    public static final int TOOL_PAN = 0;
    public static final int TOOL_PEN = 1;
    public static final int TOOL_HIGHLIGHT = 2;
    public static final int TOOL_TEXT = 3;
    public static final int TOOL_CHECK = 4;
    public static final int TOOL_CROSS = 5;
    public static final int TOOL_CIRCLE = 6;
    public static final int TOOL_ERASER = 7;

    private Bitmap bgBitmap;
    private Bitmap overlayBitmap;
    private Canvas overlayCanvas;
    private final List<Bitmap> undoStack = new ArrayList<>();

    private int tool = TOOL_PAN;
    private int color = Color.parseColor("#EF4444");
    private float strokeWidth = 8f;
    private float zoom = 1.0f;
    private float panX = 0f, panY = 0f;

    private float lastTouchX, lastTouchY;
    private Path currentPath;
    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF dstRect = new RectF();
    private Runnable onModifiedListener;

    public AnnotateView(Context ctx) {
        super(ctx);
        setBackgroundColor(Color.parseColor("#1C1C1E"));
        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setOnModifiedListener(Runnable r) { this.onModifiedListener = r; }
    public void setTool(int t) { this.tool = t; }
    public int getTool() { return tool; }
    public void setColor(int c) { this.color = c; }
    public void setStrokeWidth(float w) { this.strokeWidth = w; }
    public void setZoom(float z) {
        this.zoom = Math.max(0.6f, Math.min(3.5f, z));
        invalidate();
    }
    public float getZoom() { return zoom; }

    public void setPageBitmaps(Bitmap bg, Bitmap existingOverlay) {
        if (this.bgBitmap != null && !this.bgBitmap.isRecycled()) this.bgBitmap.recycle();
        this.bgBitmap = bg;
        clearUndo();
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
        invalidate();
    }

    public Bitmap getOverlayBitmap() { return overlayBitmap; }

    private void pushUndo() {
        if (overlayBitmap == null) return;
        if (undoStack.size() >= 15) {
            Bitmap old = undoStack.remove(0);
            if (!old.isRecycled()) old.recycle();
        }
        undoStack.add(overlayBitmap.copy(Bitmap.Config.ARGB_8888, true));
    }

    private void clearUndo() {
        for (Bitmap b : undoStack) if (!b.isRecycled()) b.recycle();
        undoStack.clear();
    }

    public void undo() {
        if (undoStack.isEmpty() || overlayBitmap == null) return;
        Bitmap prev = undoStack.remove(undoStack.size() - 1);
        overlayBitmap.eraseColor(Color.TRANSPARENT);
        overlayCanvas.drawBitmap(prev, 0, 0, null);
        prev.recycle();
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

    private void computeDstRect() {
        if (bgBitmap == null || getWidth() == 0 || getHeight() == 0) return;
        float vw = getWidth(), vh = getHeight();
        float bw = bgBitmap.getWidth(), bh = bgBitmap.getHeight();
        float baseScale = Math.min((vw - 32f) / bw, (vh - 32f) / bh);
        float dw = bw * baseScale * zoom;
        float dh = bh * baseScale * zoom;
        float left = (vw - dw) / 2f + panX;
        float top = (vh - dh) / 2f + panY;
        dstRect.set(left, top, left + dw, top + dh);
    }

    private float toBmpX(float vx) {
        return (vx - dstRect.left) * (bgBitmap.getWidth() / Math.max(1f, dstRect.width()));
    }

    private float toBmpY(float vy) {
        return (vy - dstRect.top) * (bgBitmap.getHeight() / Math.max(1f, dstRect.height()));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bgBitmap == null) return;
        computeDstRect();
        // Subtle paper shadow
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setColor(Color.argb(90, 0, 0, 0));
        canvas.drawRect(dstRect.left + 6, dstRect.top + 8, dstRect.right + 6, dstRect.bottom + 8, shadow);
        canvas.drawBitmap(bgBitmap, null, dstRect, bmpPaint);
        if (overlayBitmap != null) {
            canvas.drawBitmap(overlayBitmap, null, dstRect, bmpPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bgBitmap == null || overlayCanvas == null) return false;
        computeDstRect();
        float vx = e.getX(), vy = e.getY();

        if (tool == TOOL_PAN) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                lastTouchX = vx; lastTouchY = vy;
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                panX += (vx - lastTouchX);
                panY += (vy - lastTouchY);
                lastTouchX = vx; lastTouchY = vy;
                invalidate();
            }
            return true;
        }

        float bx = toBmpX(vx), by = toBmpY(vy);
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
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
            pushUndo();
            currentPath = new Path();
            currentPath.moveTo(bx, by);
            lastTouchX = bx; lastTouchY = by;
            return true;
        } else if (e.getAction() == MotionEvent.ACTION_MOVE && currentPath != null) {
            currentPath.quadTo(lastTouchX, lastTouchY, (bx + lastTouchX) / 2f, (by + lastTouchY) / 2f);
            lastTouchX = bx; lastTouchY = by;
            applyPaintForTool();
            overlayCanvas.drawPath(currentPath, drawPaint);
            invalidate();
            return true;
        } else if (e.getAction() == MotionEvent.ACTION_UP && currentPath != null) {
            currentPath.lineTo(bx, by);
            applyPaintForTool();
            overlayCanvas.drawPath(currentPath, drawPaint);
            currentPath = null;
            notifyModified();
            invalidate();
            return true;
        }
        return true;
    }

    private void applyPaintForTool() {
        drawPaint.setXfermode(null);
        drawPaint.setAlpha(255);
        if (tool == TOOL_ERASER) {
            drawPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            drawPaint.setStrokeWidth(strokeWidth * 4.5f);
        } else if (tool == TOOL_HIGHLIGHT) {
            drawPaint.setColor(color);
            drawPaint.setAlpha(75);
            drawPaint.setStrokeWidth(strokeWidth * 4.5f);
        } else {
            drawPaint.setColor(color);
            drawPaint.setStrokeWidth(strokeWidth);
        }
    }

    private void drawStamp(float x, float y) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color);
        p.setStrokeWidth(strokeWidth * 1.3f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        float r = strokeWidth * 4.5f + 16f;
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
        EditText input = new EditText(getContext());
        input.setHint("Введите текст...");
        new AlertDialog.Builder(getContext())
                .setTitle("Добавить текст")
                .setView(input)
                .setPositiveButton("Добавить", (d, w) -> {
                    String txt = input.getText().toString().trim();
                    if (!txt.isEmpty()) {
                        pushUndo();
                        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
                        tp.setColor(color);
                        tp.setTypeface(Typeface.DEFAULT_BOLD);
                        tp.setTextSize(strokeWidth * 4.5f + 22f);
                        overlayCanvas.drawText(txt, x, y, tp);
                        notifyModified();
                        invalidate();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }
}
