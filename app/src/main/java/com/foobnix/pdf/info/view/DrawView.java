package com.foobnix.pdf.info.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Paint.Style;
import android.graphics.Path;
import android.graphics.DashPathEffect;
import android.graphics.PointF;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import com.foobnix.android.utils.Dips;

import java.util.ArrayList;
import java.util.List;


public class DrawView extends View {
	/** What a stroke draws: the line the finger takes, or a shape spanned from where it went down to where it is. */
	public static final int SHAPE_FREE = 0;
	public static final int SHAPE_LINE = 1;
	public static final int SHAPE_ARROW = 2;
	public static final int SHAPE_RECT = 3;
	public static final int SHAPE_STAR = 4;
	/** Not a drawing: a box spanned over the page picks out the annotations it reaches. */
	public static final int SHAPE_SELECT = 5;

	/** A tap rather than a stroke, at a point on the view. */
	public interface OnTap {
		void onTap(float x, float y);
	}

	/** A box spanned with the selection tool, on the view. */
	public interface OnSelect {
		void onSelect(RectF box);
	}

	/** A drawing that can be taken and moved, rather than drawn over. */
	public interface OnDrag {
		/** Where the drawing that can be moved stands on screen, or null. */
		RectF draggable();

		/** It was let go of this far from where it stood. */
		void onDrop(float dx, float dy);
	}

	private final List<PointF> points = new ArrayList<PointF>();
	private final CornerPathEffect freeCorners = new CornerPathEffect(10);
	Paint paint = new Paint();
	{
        paint.setColor(Color.LTGRAY);
		paint.setStrokeWidth(Dips.dpToPx(4));
		paint.setPathEffect(freeCorners);
		paint.setStrokeJoin(Paint.Join.ROUND);
		paint.setStrokeCap(Paint.Cap.ROUND);
		paint.setAntiAlias(true);
		paint.setDither(true);
		paint.setStyle(Style.STROKE);
	}
	private Runnable onFinishDraw;
	private OnTap onTap;
	private OnDrag onDrag;
	// The drawing being moved, while the finger takes it, and how far it has gone
	private RectF dragged;
	private float dragX, dragY;
	private final Paint dragPaint = new Paint();
	{
		dragPaint.setStyle(Style.STROKE);
		dragPaint.setStrokeWidth(Dips.dpToPx(2));
		dragPaint.setPathEffect(new DashPathEffect(new float[] {Dips.dpToPx(6), Dips.dpToPx(4)}, 0));
		dragPaint.setColor(Color.GRAY);
		dragPaint.setAntiAlias(true);
	}
	private OnSelect onSelect;
	// The box being spanned with the selection tool, and the annotations picked out with it
	private final RectF box = new RectF();
	private boolean spanning;
	private final List<RectF> marked = new ArrayList<>();
	private final Paint markPaint = new Paint();
	{
		markPaint.setStyle(Style.FILL);
		markPaint.setColor(Color.argb(0x40, 0x21, 0x96, 0xF3));
		markPaint.setAntiAlias(true);
	}
	private int shape = SHAPE_FREE;
	private float downX, downY;
	private boolean moved;
	private final int touchSlop;

	public DrawView(Context context, AttributeSet attrs) {
		super(context, attrs);
		touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
	}

	/** How wide the line the page keeps is on screen where the finger is, in pixels; 0 if not known. */
	public interface WidthSource {
		float widthAt(float x, float y);
	}

	private WidthSource widthSource;
	private float baseWidth = Dips.dpToPx(4);

	/** The line is drawn as wide as the page will keep it, at the zoom it is shown at. */
	public void setWidthSource(WidthSource widthSource) {
		this.widthSource = widthSource;
	}

    public void setColor(int color, float width) {
		paint.setColor(color);
		// Only until the finger is down: then the width the page keeps the line at, on screen
		baseWidth = Math.max(1, Math.round(Dips.dpToPx(2) * width));
        paint.setStrokeWidth(baseWidth);
	}

	private boolean dashed;

	/** The line is drawn dotted, as the page will keep it (StrokeDash). */
	public void setDashed(boolean dashed) {
		this.dashed = dashed;
		invalidate();
	}

	/** One of the SHAPE_*, or less than 0 for none: the pen is lifted, and only taps and moves are taken. */
	public void setShape(int shape) {
		this.shape = shape;
		// A shape keeps the corners it is drawn with; the free line is smoothed as it was
		paint.setPathEffect(shape == SHAPE_FREE ? freeCorners : null);
	}

	@Override
	protected void onDraw(Canvas canvas) {
		super.onDraw(canvas);
		if (dashed && points.size() > 1 && shape >= 0 && shape != SHAPE_SELECT) {
			// The dashes the page will keep, in the width the line is drawn here
			final Path dashes = new Path();
			for (List<PointF> dash : StrokeDash.dash(points, paint.getStrokeWidth(), shape != SHAPE_FREE)) {
				for (int i = 0; i < dash.size(); i++) {
					final PointF p = dash.get(i);
					if (i == 0) {
						dashes.moveTo(p.x, p.y);
					} else {
						dashes.lineTo(p.x, p.y);
					}
				}
			}
			canvas.drawPath(dashes, paint);
		} else {
			canvas.drawPath(pointsPath, paint);
		}
		for (final RectF rect : marked) {
			canvas.drawRect(rect, markPaint);
			canvas.drawRect(rect, dragPaint);
		}
		if (spanning) {
			canvas.drawRect(box, dragPaint);
		}
		if (dragged != null) {
			final RectF at = new RectF(dragged);
			at.offset(dragX, dragY);
			canvas.drawRect(at, dragPaint);
		}
	}

	/** The annotations picked out, shaded where they stand on screen. */
	public void setMarked(List<RectF> rects) {
		marked.clear();
		marked.addAll(rects);
		invalidate();
	}

	public void clear() {
		spanning = false;
		points.clear();
		pointsPath.reset();
		invalidate();

	}

	Path pointsPath = new Path();

	@Override
	public boolean onTouchEvent(MotionEvent event) {
		final float x = event.getX();
		final float y = event.getY();
		if (event.getAction() == MotionEvent.ACTION_DOWN) {
			downX = x;
			downY = y;
			moved = false;
			// As wide as the line will be once the page has it: before, the line drawn was a fixed
			// width on screen, and came out thinner or thicker when let go
			final float kept = widthSource == null ? 0 : widthSource.widthAt(x, y);
			paint.setStrokeWidth(kept > 0 ? kept : baseWidth);
			// A finger down on the drawing picked out takes it, to move it
			final RectF draggable = onDrag == null ? null : onDrag.draggable();
			if (draggable != null) {
				final RectF reach = new RectF(draggable);
				reach.inset(-touchSlop, -touchSlop);
				dragged = reach.contains(x, y) ? draggable : null;
			} else {
				dragged = null;
			}
			dragX = 0;
			dragY = 0;
			points.clear();
			pointsPath.reset();
			pointsPath.moveTo(x, y);
			points.add(new PointF(x, y));
			invalidate();
		}
		if (event.getAction() == MotionEvent.ACTION_MOVE) {
			if (!moved && Math.hypot(x - downX, y - downY) < touchSlop) {
				return true;
			}
			moved = true;
			if (dragged != null) {
				dragX = x - downX;
				dragY = y - downY;
			} else if (shape < 0) {
				return true;
			} else if (shape == SHAPE_SELECT) {
				spanning = true;
				box.set(Math.min(downX, x), Math.min(downY, y), Math.max(downX, x), Math.max(downY, y));
			} else if (shape == SHAPE_FREE) {
				pointsPath.lineTo(x, y);
				points.add(new PointF(x, y));
			} else {
				shapeTo(x, y);
			}
			invalidate();
		}
		if (event.getAction() == MotionEvent.ACTION_UP) {
			if (dragged != null && moved) {
				dragged = null;
				clear();
				onDrag.onDrop(dragX, dragY);
				return true;
			}
			final boolean onDragged = dragged != null;
			dragged = null;
			if (!moved && shape == SHAPE_FREE && !onDragged && onFinishDraw != null) {
				// A tap with the free pen is a dot where it touched: the one point taken on
				// ACTION_DOWN, a stroke of its own that the page draws round, as thick as a line
				onFinishDraw.run();
				return true;
			}
			if (!moved) {
				// With the other tools a tap picks out what is under it instead of leaving a dot
				clear();
				if (onTap != null) {
					onTap.onTap(x, y);
				}
				return true;
			}
			if (shape == SHAPE_SELECT) {
				final RectF spanned = new RectF(box);
				clear();
				if (onSelect != null) {
					onSelect.onSelect(spanned);
				}
			} else if (shape < 0) {
				clear();
			} else if (onFinishDraw != null) {
				onFinishDraw.run();
			}

		}

		return true;
	}

	/**
	 * The shape from where the finger went down to where it is now, as the points of one line
	 * through its corners - the way the page keeps a stroke - and the path drawn from them.
	 */
	private void shapeTo(float x, float y) {
		points.clear();
		if (shape == SHAPE_LINE) {
			add(downX, downY);
			add(x, y);
		} else if (shape == SHAPE_ARROW) {
			final double angle = Math.atan2(y - downY, x - downX);
			final double length = Math.hypot(x - downX, y - downY);
			final double head = Math.min(Math.max(Dips.dpToPx(14), paint.getStrokeWidth() * 3), length / 2);
			final double spread = Math.toRadians(28);
			// The shaft to the tip, then out to one barb, back to the tip and out to the other
			add(downX, downY);
			add(x, y);
			add((float) (x - head * Math.cos(angle - spread)), (float) (y - head * Math.sin(angle - spread)));
			add(x, y);
			add((float) (x - head * Math.cos(angle + spread)), (float) (y - head * Math.sin(angle + spread)));
		} else if (shape == SHAPE_RECT) {
			add(downX, downY);
			add(x, downY);
			add(x, y);
			add(downX, y);
			add(downX, downY);
		} else if (shape == SHAPE_STAR) {
			// A regular star, as large as fits the box the finger spans
			final float cx = (downX + x) / 2;
			final float cy = (downY + y) / 2;
			final float outer = Math.min(Math.abs(x - downX), Math.abs(y - downY)) / 2;
			final float inner = outer * 0.4f;
			for (int i = 0; i <= 10; i++) {
				final double a = Math.toRadians(-90 + 36 * (i % 10));
				final float r = i % 2 == 0 ? outer : inner;
				add((float) (cx + r * Math.cos(a)), (float) (cy + r * Math.sin(a)));
			}
		}
		pointsPath.reset();
		for (int i = 0; i < points.size(); i++) {
			final PointF p = points.get(i);
			if (i == 0) {
				pointsPath.moveTo(p.x, p.y);
			} else {
				pointsPath.lineTo(p.x, p.y);
			}
		}
	}

	/** A point of its own each time: the page moves the points it is handed in place. */
	private void add(float x, float y) {
		points.add(new PointF(x, y));
	}

	public List<PointF> getPoints() {
		return points;
	}

	public void setOnFinishDraw(Runnable onFinishDraw) {
		this.onFinishDraw = onFinishDraw;
	}

	public void setOnTap(OnTap onTap) {
		this.onTap = onTap;
	}

	public void setOnSelect(OnSelect onSelect) {
		this.onSelect = onSelect;
	}

	public void setOnDrag(OnDrag onDrag) {
		this.onDrag = onDrag;
	}

}
