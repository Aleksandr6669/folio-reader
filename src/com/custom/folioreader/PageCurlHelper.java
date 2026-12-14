package com.custom.folioreader;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

/**
 * Draws realistic Apple Books style corner/edge paper curl.
 * Supports both horizontal edge drags and diagonal corner drags (top/bottom corners).
 */
public class PageCurlHelper {
    private final Path clipFront = new Path();
    private final Path foldBack = new Path();
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint backPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint creasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimPaint = new Paint();

    public interface PageDrawer {
        void draw(Canvas c);
    }

    /**
     * @param canvas     Target canvas
     * @param w          View width
     * @param h          View height
     * @param dir        +1 = turning forward (right-to-left), -1 = turning backward (left-to-right)
     * @param dragX      0..w progress of horizontal pull
     * @param touchY     Current finger Y (0..h), tilts the fold angle when near top/bottom corners
     * @param backColor  Paper back color (e.g. #EFE7D4 for paper, #F2F2F7 for PDF/photo)
     * @param underPage  Draws the page revealed underneath
     * @param topPage    Draws the page being curled away
     */
    public void drawCurl(Canvas canvas, int w, int h, int dir, float dragX, float touchY,
                         int backColor, PageDrawer underPage, PageDrawer topPage) {
        if (w <= 0 || h <= 0) return;
        float progress = Math.max(0f, Math.min(1f, dragX / w));
        // Edge X of the fold at the vertical midpoint
        float midEdgeX = (dir > 0) ? (w - dragX) : dragX;

        // Tilt the fold line when finger is near top or bottom corner (realistic corner curl!)
        float ny = Math.max(-1f, Math.min(1f, (touchY - h * 0.5f) / (h * 0.5f)));
        // Tilt is strongest in the middle of the turn and fades to 0 at start/end
        float tiltStrength = (float) Math.sin(progress * Math.PI) * w * 0.24f;
        float tilt = ny * tiltStrength * (dir > 0 ? 1f : -1f);

        float topX = midEdgeX - tilt;
        float botX = midEdgeX + tilt;

        // 1. Draw the revealed page underneath
        underPage.draw(canvas);

        // Subtle ambient shadow on underneath page
        int dimAlpha = Math.round(55 * (dir > 0 ? (1f - progress) : progress));
        if (dimAlpha > 2) {
            dimPaint.setColor(Color.argb(dimAlpha, 0, 0, 0));
            canvas.drawRect(0, 0, w, h, dimPaint);
        }

        // 2. Clip and draw the top (curling) page to the left of the fold line
        clipFront.reset();
        clipFront.moveTo(0, 0);
        clipFront.lineTo(topX, 0);
        clipFront.lineTo(botX, h);
        clipFront.lineTo(0, h);
        clipFront.close();

        canvas.save();
        canvas.clipPath(clipFront);
        topPage.draw(canvas);
        canvas.restore();

        // 3. Draw the folded-back paper flap (curled underside of the page)
        float curlWidth = Math.max(18f, Math.min(w * 0.22f, dragX * 0.32f));
        if (dir < 0) curlWidth = Math.max(18f, Math.min(w * 0.22f, (w - dragX) * 0.32f));

        float backTopX = topX - curlWidth;
        float backBotX = botX - curlWidth;

        foldBack.reset();
        foldBack.moveTo(backTopX, 0);
        foldBack.lineTo(topX, 0);
        foldBack.lineTo(botX, h);
        foldBack.lineTo(backBotX, h);
        foldBack.close();

        // Paper gradient on the curled flap (bright highlight near the fold, softer toward tip)
        int lightPaper = blendColor(backColor, Color.WHITE, 0.35f);
        int shadePaper = blendColor(backColor, Color.BLACK, 0.14f);
        backPaint.setShader(new LinearGradient(
                midEdgeX - curlWidth, 0, midEdgeX, 0,
                new int[]{shadePaper, lightPaper, backColor},
                new float[]{0f, 0.65f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawPath(foldBack, backPaint);

        // Crisp subtle paper edge line on the outer edge of the curled flap
        creasePaint.setColor(Color.argb(55, 0, 0, 0));
        creasePaint.setStrokeWidth(2f);
        canvas.drawLine(backTopX, 0, backBotX, h, creasePaint);

        // 4. Cast realistic drop shadow to the right of the fold onto the underneath page
        float shadowW = Math.max(24f, w * 0.065f);
        Path shadowPath = new Path();
        shadowPath.moveTo(topX, 0);
        shadowPath.lineTo(topX + shadowW, 0);
        shadowPath.lineTo(botX + shadowW, h);
        shadowPath.lineTo(botX, h);
        shadowPath.close();

        shadowPaint.setShader(new LinearGradient(
                midEdgeX, 0, midEdgeX + shadowW, 0,
                Color.argb(120, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawPath(shadowPath, shadowPaint);
    }

    private static int blendColor(int c1, int c2, float ratio) {
        float ir = 1f - ratio;
        int r = Math.round(Color.red(c1) * ir + Color.red(c2) * ratio);
        int g = Math.round(Color.green(c1) * ir + Color.green(c2) * ratio);
        int b = Math.round(Color.blue(c1) * ir + Color.blue(c2) * ratio);
        return Color.rgb(r, g, b);
    }
}
