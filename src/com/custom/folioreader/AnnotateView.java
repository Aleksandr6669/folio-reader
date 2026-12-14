package com.custom.folioreader;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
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

    private Bitmap bgBitmap;
    private Bitmap overlayBitmap;
    private Canvas overlayCanvas;
    private final List<Bitmap> undoStack = new ArrayList<>();
    private final List<Bitmap> redoStack = new ArrayList<>();

    private int tool = TOOL_PEN;
    private int color = Color.parseColor("#1D4ED8"); // Classic blue pen default
    private float strokeWidth = 3.0f;                // Finer default for tests & cursive
    private float textSizePx = 28f;
    private int textFontIdx = 0;                     // 0=Sans, 1=Bold, 2=Italic, 3=Serif
    private float zoom = 1.0f;
    private float panX = 0f, panY = 0f;

    private float startBmpX, startBmpY, curBmpX, curBmpY;
    private float lastTouchX, lastTouchY;
    private float lastMidX, lastMidY;
    private boolean twoFingerMode = false;
    private boolean draggingShape = false;
    private Path currentPath;

    private final ScaleGestureDetector scaleDetector;
    private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint previewPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF dstRect = new RectF();
    private Runnable onModifiedListener;

    public AnnotateView(Context ctx) {
        super(ctx);
        setBackgroundColor(Color.parseColor("#E5E5EA"));
        drawPaint.setStyle(Paint.Style.STROKE);
        drawPaint.setStrokeCap(Paint.Cap.ROUND);
        drawPaint.setStrokeJoin(Paint.Join.ROUND);
        previewPaint.setStyle(Paint.Style.STROKE);
        previewPaint.setStrokeCap(Paint.Cap.ROUND);
        previewPaint.setStrokeJoin(Paint.Join.ROUND);
        scaleDetector = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoom = Math.max(0.6f, Math.min(4.5f, zoom * d.getScaleFactor()));
                invalidate();
                return true;
            }
        });
    }

    public void setOnModifiedListener(Runnable r) { this.onModifiedListener = r; }
    public void setTool(int t) { this.tool = t; }
    public int getTool() { return tool; }
    public void setColor(int c) { this.color = c; }
    public int getColor() { return color; }
    public void setStrokeWidth(float w) { this.strokeWidth = w; }
    public float getStrokeWidth() { return strokeWidth; }
    public void setZoom(float z) {
        this.zoom = Math.max(0.6f, Math.min(4.0f, z));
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
        invalidate();
    }

    public Bitmap getOverlayBitmap() { return overlayBitmap; }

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

    private void computeDstRect() {
        if (bgBitmap == null || getWidth() == 0 || getHeight() == 0) return;
        float vw = getWidth(), vh = getHeight();
        float bw = bgBitmap.getWidth(), bh = bgBitmap.getHeight();
        float baseScale = Math.min((vw - 24f) / bw, (vh - 24f) / bh);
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
    private float toViewX(float bx) {
        return dstRect.left + bx * (dstRect.width() / Math.max(1f, bgBitmap.getWidth()));
    }
    private float toViewY(float by) {
        return dstRect.top + by * (dstRect.height() / Math.max(1f, bgBitmap.getHeight()));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bgBitmap == null) return;
        computeDstRect();
        Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadow.setColor(Color.argb(45, 0, 0, 0));
        canvas.drawRect(dstRect.left + 4, dstRect.top + 6, dstRect.right + 4, dstRect.bottom + 6, shadow);
        canvas.drawBitmap(bgBitmap, null, dstRect, bmpPaint);
        if (overlayBitmap != null) {
            canvas.drawBitmap(overlayBitmap, null, dstRect, bmpPaint);
        }
        // Live preview for straight line / rectangle
        if (draggingShape) {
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
                    undo(); // cancel accidental 1-finger dot before 2nd finger landed
                }
                draggingShape = false;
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
