package com.android.settings.deviceinfo.aboutphone;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

/**
 * Circular usage ring for the Xandroid About RAM/storage tiles.
 * Track + accent arc, round cap, starts at top.
 */
public class XandroidRingView extends View {

    private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mBounds = new RectF();
    private int mPercent;

    public XandroidRingView(Context context) {
        this(context, null);
    }

    public XandroidRingView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = context.getResources().getDisplayMetrics().density;
        mTrackPaint.setStyle(Paint.Style.STROKE);
        mTrackPaint.setStrokeWidth(9f * density);
        mTrackPaint.setColor(0x33808080);
        mArcPaint.setStyle(Paint.Style.STROKE);
        mArcPaint.setStrokeWidth(9f * density);
        mArcPaint.setStrokeCap(Paint.Cap.ROUND);
        mArcPaint.setColor(resolveAccent(context));
    }

    private static int resolveAccent(Context context) {
        TypedValue value = new TypedValue();
        if (context.getTheme().resolveAttribute(
                android.R.attr.colorAccent, value, true)
                && value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return value.data;
        }
        return 0xFF4C8DFF;
    }

    public void setPercent(int percent) {
        mPercent = Math.max(0, Math.min(100, percent));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float inset = mArcPaint.getStrokeWidth() / 2f + 1f;
        mBounds.set(inset, inset, getWidth() - inset, getHeight() - inset);
        canvas.drawArc(mBounds, 0f, 360f, false, mTrackPaint);
        if (mPercent > 0) {
            canvas.drawArc(mBounds, -90f, mPercent * 3.6f, false, mArcPaint);
        }
    }
}
