package com.foobnix.pdf.info.view;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.Pair;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.PopupWindow;
import android.widget.ScrollView;

import androidx.core.graphics.ColorUtils;

import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.IMG;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.info.wrapper.MagicHelper;

import org.ebookdroid.core.codec.Annotation;

import java.util.List;

import java.util.ArrayList;

/**
 * The drawing panel: what the pen draws, how thick and in which colour, and the eraser for an
 * annotation picked out on the page. It stands in a dialog, or - pinned - docked at the foot
 * of the book above its bottom bar, where it stays while the bars come and go.
 */
public class DrawPanel {

    /** No tool picked: the panel is open, the pen lifted. */
    public static final int NO_TOOL = -1;

    /** The pen draws from now on, with the tool, colour and width it had last. */
    public static void startPen() {
        if (!AppState.DRAW_COLORS.contains(AppState.get().drawColor)) {
            AppState.get().drawColor = AppState.DRAW_COLORS.get(0);
        }
        AppState.get().editLineWidth = nearestDrawWidth(AppState.get().editLineWidth);
        AppState.get().annotationDrawColor = AppState.get().drawColor;
        // The eraser taken up stays up: the panel shown again after each drawing it erases
        if (AppState.get().editWith != AppState.EDIT_DELETE) {
            AppState.get().editWith = AppState.EDIT_PEN;
        }
    }

    /** The pen is put down: the page takes touches again and nothing stays picked out. */
    public static void stopPen(DocumentController controller, DrawView drawView, Runnable onClose) {
        AppState.get().editWith = AppState.EDIT_NONE;
        AppState.get().annotationDrawColor = "";
        drawView.setVisibility(View.GONE);
        drawView.setOnTap(null);
        drawView.setOnDrag(null);
        drawView.setOnSelect(null);
        drawView.clear();
        drawView.setMarked(new ArrayList<>());
        controller.clearAnnotationSelection();
        controller.pickedAnnotations.clear();
        controller.handler.postDelayed(onClose, 500);
    }

    /** The panel's controls, wired to the pen; the dialog and the dock both show these. */
    public static View create(LayoutInflater inflater, final DocumentController controller, final DrawView drawView,
                              final Runnable onClose) {
        final View panel = inflater.inflate(R.layout.draw_panel, null, false);
        final ImageView delete = panel.findViewById(R.id.drawDelete);
        final View widthLine = panel.findViewById(R.id.drawWidthLine);
        final LinearLayout colors = panel.findViewById(R.id.drawColors);
        // In the order of DrawView's SHAPE_*, the last picking out rather than drawing
        final int[] tools = {R.id.drawFree, R.id.drawLine, R.id.drawArrow, R.id.drawRect, R.id.drawStar, R.id.drawSelect};
        for (int tool : tools) {
            pressable(panel.findViewById(tool), TintUtil.SWATCH_RADIUS);
        }
        pressable(panel.findViewById(R.id.drawWidth), TintUtil.SWATCH_RADIUS);
        pressable(delete, TintUtil.SWATCH_RADIUS);

        final Runnable updatePen = () -> {
            final int color = Color.parseColor(AppState.get().drawColor);
            // With no tool picked the pen is lifted: the page turns, scrolls and is tapped as
            // it is without the panel, which stays open to pick a tool again - unless a drawing
            // is picked out, which the layer above the page stays for, to move it
            final boolean drawing = AppState.get().editShape != NO_TOOL;
            drawView.setShape(AppState.get().editShape);
            if (!drawing) {
                drawView.clear();
            }
            // What the selection tool picked out is let go of once another tool is picked
            if (AppState.get().editShape != DrawView.SHAPE_SELECT) {
                controller.pickedAnnotations.clear();
            }
            final List<RectF> marked = new ArrayList<>();
            for (Pair<Annotation, RectF> picked : controller.pickedAnnotations) {
                marked.add(picked.second);
            }
            drawView.setMarked(marked);
            drawView.setColor(IMG.alphaColor(AppState.get().editAlphaColor, AppState.get().drawColor),
                              AppState.get().editLineWidth);
            drawView.setDashed(AppState.get().editLineDashed);
            drawView.setVisibility(drawing || controller.selectedAnnotation != null ? View.VISIBLE : View.GONE);
            updateDelete(controller, delete);

            // The tool in use is ringed, in the colour the panel draws its marks in, and filled
            // in that colour too while it is locked
            for (int i = 0; i < tools.length; i++) {
                final ImageView tool = panel.findViewById(tools[i]);
                if (i == AppState.get().editShape) {
                    final ColorStateList tint = tool.getImageTintList();
                    final int ring = tint != null ? tint.getDefaultColor() : TintUtil.color;
                    TintUtil.setColorSwatchOutline(tool, ring);
                    if (AppState.get().isEditShapeLocked) {
                        // Locked: a small dot in the ring's top-left corner, in the ring's colour
                        final GradientDrawable dot = new GradientDrawable();
                        dot.setShape(GradientDrawable.OVAL);
                        dot.setColor(ring);
                        final LayerDrawable lockedMark = new LayerDrawable(new Drawable[]{tool.getBackground(), dot});
                        final int size = Dips.dpToPx(7);
                        lockedMark.setLayerGravity(1, Gravity.TOP | Gravity.LEFT);
                        lockedMark.setLayerSize(1, size, size);
                        lockedMark.setLayerInset(1, Dips.dpToPx(5), Dips.dpToPx(5), 0, 0);
                        tool.setBackground(lockedMark);
                    }
                } else {
                    tool.setBackground(null);
                }
            }

            // The width as a line that thick, in the pen's colour, dotted if the pen is
            widthLine.setBackground(lineSample(color, AppState.get().editLineDashed));
            widthLine.getLayoutParams().height = Math.min(Dips.dpToPx(12), drawWidthPx(AppState.get().editLineWidth));
            widthLine.requestLayout();

            // The colour in use carries a tick
            for (int i = 0; i < AppState.DRAW_COLORS.size(); i++) {
                final ImageView swatch = (ImageView) colors.getChildAt(i);
                final String name = AppState.DRAW_COLORS.get(i);
                if (name.equals(AppState.get().drawColor)) {
                    swatch.setImageResource(R.drawable.glyphicons_239_check);
                    swatch.setColorFilter(MagicHelper.isColorDark(Color.parseColor(name)) ? Color.WHITE : Color.BLACK);
                } else {
                    swatch.setImageDrawable(null);
                }
            }
        };

        for (int i = 0; i < tools.length; i++) {
            final int shape = i;
            panel.findViewById(tools[i]).setOnClickListener(v -> {
                // The tool in use, tapped again, is put down; a tool tapped is not locked
                AppState.get().editShape = AppState.get().editShape == shape ? NO_TOOL : shape;
                AppState.get().isEditShapeLocked = false;
                AppState.get().editWith = AppState.EDIT_PEN;
                updatePen.run();
            });
            // A long press picks the tool and locks it: it stays picked after each drawing
            panel.findViewById(tools[i]).setOnLongClickListener(v -> {
                AppState.get().editShape = shape;
                AppState.get().isEditShapeLocked = true;
                AppState.get().editWith = AppState.EDIT_PEN;
                updatePen.run();
                return true;
            });
        }

        for (int i = 0; i < AppState.DRAW_COLORS.size(); i++) {
            final String name = AppState.DRAW_COLORS.get(i);
            final ImageView swatch = new ImageView(panel.getContext());
            // Round, with no frame: kept out of the pass that rings the dialog's shapes
            TintUtil.setColorSwatch(swatch, Color.parseColor(name));
            ((GradientDrawable) swatch.getBackground()).setStroke(0, Color.TRANSPARENT);
            swatch.setTag("no_tint");
            swatch.setPadding(Dips.DP_8, Dips.DP_8, Dips.DP_8, Dips.DP_8);
            swatch.setContentDescription(name);
            pressable(swatch, TintUtil.SWATCH_RADIUS);
            // Eight of them fit in a phone's width beside the dock's buttons
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Dips.dpToPx(32), Dips.dpToPx(32));
            params.rightMargin = Dips.DP_4;
            colors.addView(swatch, i, params);
            swatch.setOnClickListener(v -> {
                AppState.get().drawColor = name;
                AppState.get().annotationDrawColor = name;
                updatePen.run();
                // The drawing picked out takes the colour too
                if (controller.selectedAnnotation != null) {
                    controller.styleSelectedAnnotation(Color.parseColor(name), 0);
                }
            });
        }

        panel.findViewById(R.id.drawWidth).setOnClickListener(v -> showDrawWidths(v, () -> {
            updatePen.run();
            // The drawing picked out takes the width too, in the units a new one is drawn with
            if (controller.selectedAnnotation != null) {
                controller.styleSelectedAnnotation(null, AppState.get().editLineWidth * 3);
            }
        }));

        // A tap on the page picks out the annotation under it, which can then be erased
        updateDelete(controller, delete);
        // The line drawn is as wide as the page keeps it: the pen's width in page units (three
        // per step, as saveChanges writes it), at the zoom the page under the finger is shown at
        drawView.setWidthSource((x, y) -> {
            final float unit = controller.pageUnitOnScreen(x, y);
            return unit > 0 ? AppState.get().editLineWidth * 3 * unit : 0;
        });
        drawView.setOnTap((x, y) -> {
            if (AppState.get().editShape == DrawView.SHAPE_SELECT) {
                // With the selection tool a tap picks out the annotation on top under it, or
                // lets go of it if it was picked out already
                final int reach = Dips.DP_6;
                final List<Pair<Annotation, RectF>> under = controller.annotationsIn(new RectF(x - reach, y - reach, x + reach, y + reach));
                if (!under.isEmpty()) {
                    final Pair<Annotation, RectF> top = under.get(under.size() - 1);
                    if (!removePicked(controller, top.first)) {
                        controller.pickedAnnotations.add(top);
                    }
                }
                updatePen.run();
                return;
            }
            final boolean hadPicked = controller.selectedAnnotation != null;
            final Annotation picked = controller.selectAnnotationAt(x, y);
            // Docked, the panel stays while the book's panels come and go: a tap on the page
            // with nothing on it to pick, or to let go of, shows them or puts them away - with
            // the pen lifted only. A tap with a drawing tool in hand is drawing, not reading.
            if (picked == null && !hadPicked && isDocked(controller) && AppState.get().editShape == NO_TOOL) {
                controller.togglePanels();
            }
            updatePen.run();
        });
        // The drawing picked out is taken with a finger and put elsewhere on its page
        drawView.setOnDrag(new DrawView.OnDrag() {
            @Override public RectF draggable() {
                // The selection tool spans its box wherever the finger goes down
                if (AppState.get().editShape == DrawView.SHAPE_SELECT) {
                    return null;
                }
                return controller.selectedAnnotationOnScreen();
            }

            @Override public void onDrop(float dx, float dy) {
                controller.moveSelectedAnnotation(dx, dy);
                updatePen.run();
            }
        });
        // A box spanned with the selection tool adds what it reaches to what is picked out
        drawView.setOnSelect(box -> {
            for (Pair<Annotation, RectF> found : controller.annotationsIn(box)) {
                if (!isPicked(controller, found.first)) {
                    controller.pickedAnnotations.add(found);
                }
            }
            updatePen.run();
        });
        delete.setOnClickListener(v -> {
            if (!controller.pickedAnnotations.isEmpty()) {
                // All that the selection tool picked out, at once; the tool is put down after,
                // unless it is locked
                controller.deletePickedAnnotations();
                if (!AppState.get().isEditShapeLocked) {
                    AppState.get().editShape = NO_TOOL;
                }
            } else if (controller.selectedAnnotation != null) {
                controller.deleteSelectedAnnotation();
            } else {
                // Nothing picked out: the eraser is taken up, or put down, and a tap on a
                // drawing on the page then erases it; the pen is put down for it
                final boolean erasing = AppState.get().editWith == AppState.EDIT_DELETE;
                AppState.get().editWith = erasing ? AppState.EDIT_PEN : AppState.EDIT_DELETE;
                if (!erasing) {
                    AppState.get().editShape = NO_TOOL;
                }
            }
            updatePen.run();
        });

        drawView.setOnFinishDraw(() -> {
            controller.clearAnnotationSelection();
            controller.saveChanges(drawView.getPoints(), Color.parseColor(AppState.get().drawColor));
            drawView.clear();
            controller.saveAnnotationsToFile();
            controller.handler.postDelayed(onClose, 500);
            // Every tool, the free line too, draws once and is put down, unless it is locked
            if (!AppState.get().isEditShapeLocked) {
                AppState.get().editShape = NO_TOOL;
                updatePen.run();
            }
        });

        updatePen.run();
        return panel;
    }

    /** The dock at the foot of the book, as each reading screen lays it out, or null. */
    private static ViewGroup dock(DocumentController controller) {
        final View dock = controller.getActivity().findViewById(R.id.drawDock);
        return dock instanceof ViewGroup ? (ViewGroup) dock : null;
    }

    public static boolean isDocked(DocumentController controller) {
        final ViewGroup dock = dock(controller);
        return dock != null && dock.getVisibility() == View.VISIBLE;
    }

    /**
     * Shows the panel docked above the book's bottom bar, with a button that puts it back in a
     * window and one that puts the pen down.
     */
    public static void showDocked(final DocumentController controller, final DrawView drawView, final Runnable onClose,
                                  final Runnable unpin) {
        final ViewGroup dock = dock(controller);
        if (dock == null) {
            return;
        }
        final Context context = dock.getContext();
        final LayoutInflater inflater = LayoutInflater.from(context);
        dock.removeAllViews();

        final DrawPanelLayout panel = (DrawPanelLayout) create(inflater, controller, drawView, onClose);
        final LinearLayout buttons = new LinearLayout(context);
        final LinearLayout row = new LinearLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                // Where the panel stands on one line, the pin and the close button stand on it
                // too, side by side, so the dock is one line high
                int side = 0;
                for (int i = 0; i < buttons.getChildCount(); i++) {
                    final LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) buttons.getChildAt(i).getLayoutParams();
                    side += lp.width + lp.leftMargin + lp.rightMargin;
                }
                final boolean oneLine = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
                        && panel.oneLineWidth() + side <= MeasureSpec.getSize(widthMeasureSpec);
                buttons.setOrientation(oneLine ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final GradientDrawable sheet = new GradientDrawable();
        // The colour the book's bars are, and as see-through: docked on them, it is one of them
        sheet.setColor(ColorUtils.setAlphaComponent(TintUtil.readerPanelColor(), AppState.get().transparencyUI));
        // Square and the width of the screen, as the bar it stands on
        row.setBackground(sheet);
        row.setElevation(Dips.DP_8);
        // Touches on the sheet are the panel's, not the page's under it
        row.setClickable(true);

        row.addView(panel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        buttons.setOrientation(LinearLayout.VERTICAL);
        buttons.addView(dockButton(context, R.drawable.glyphicons_415_push_pin, R.string.draw_unpin, v -> {
            hideDock(controller);
            unpin.run();
        }));
        buttons.addView(dockButton(context, R.drawable.glyphicons_599_menu_close, R.string.close, v -> {
            AppState.get().isDrawPanelPinned = false;
            hideDock(controller);
            stopPen(controller, drawView, onClose);
        }));
        row.addView(buttons, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dock.addView(row);
        dock.setVisibility(View.VISIBLE);
        // The panel's marks take the colours the bars give theirs
        TxtUtils.updateAllLinks(row, false);
        // The pin stands ringed: the panel is pinned, and a tap lets it go
        final ImageView pin = (ImageView) buttons.getChildAt(0);
        final ColorStateList tint = pin.getImageTintList();
        TintUtil.setColorSwatchOutline(pin, tint != null ? tint.getDefaultColor() : TintUtil.color);
    }

    public static void hideDock(DocumentController controller) {
        final ViewGroup dock = dock(controller);
        if (dock != null) {
            dock.removeAllViews();
            dock.setVisibility(View.GONE);
        }
    }

    private static ImageView dockButton(Context context, int icon, int description, View.OnClickListener onClick) {
        final ImageView button = new ImageView(context);
        button.setImageResource(icon);
        button.setContentDescription(context.getString(description));
        button.setPadding(Dips.DP_8, Dips.DP_8, Dips.DP_8, Dips.DP_8);
        button.setOnClickListener(onClick);
        pressable(button, TintUtil.SWATCH_RADIUS);
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Dips.dpToPx(36), Dips.dpToPx(36));
        params.setMargins(Dips.DP_4, Dips.DP_4, Dips.DP_6, Dips.DP_4);
        button.setLayoutParams(params);
        return button;
    }

    /**
     * The eraser: there while a drawing is picked out, to erase it - and in musician's mode
     * always, as a tap on the page turns it there rather than picking a drawing out, so the
     * eraser is taken up instead and the drawing tapped. Ringed while it has one to erase.
     */
    /** Whether an annotation is among those the selection tool picked out: the very one, not one alike. */
    private static boolean isPicked(DocumentController controller, Annotation annotation) {
        for (Pair<Annotation, RectF> picked : controller.pickedAnnotations) {
            if (picked.first == annotation) {
                return true;
            }
        }
        return false;
    }

    /** Lets go of an annotation the selection tool picked out; false if it was not. */
    private static boolean removePicked(DocumentController controller, Annotation annotation) {
        for (int i = 0; i < controller.pickedAnnotations.size(); i++) {
            if (controller.pickedAnnotations.get(i).first == annotation) {
                controller.pickedAnnotations.remove(i);
                return true;
            }
        }
        return false;
    }

    private static void updateDelete(DocumentController controller, ImageView delete) {
        final boolean picked = controller.selectedAnnotation != null || !controller.pickedAnnotations.isEmpty();
        // Out of sight rather than gone, so the colours beside it never move when it comes
        delete.setVisibility(picked || controller.isMusicianMode() ? View.VISIBLE : View.INVISIBLE);
        if (picked || AppState.get().editWith == AppState.EDIT_DELETE) {
            final ColorStateList tint = delete.getImageTintList();
            TintUtil.setColorSwatchOutline(delete, tint != null ? tint.getDefaultColor() : TintUtil.color);
        } else {
            delete.setBackground(null);
        }
    }

    /**
     * A press shows on the button: a grey wash over it in its own round, drawn over whatever
     * the button carries - a swatch's colour, a tool's ring - and read on a bar or a sheet alike.
     */
    private static void pressable(View view, float radius) {
        final GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        view.setForeground(new RippleDrawable(ColorStateList.valueOf(Color.parseColor("#66888888")), null, mask));
    }

    /** The pen's widths, each as a line that thick, under the button that shows the one in use. */
    private static void showDrawWidths(final View button, final Runnable updatePen) {
        final Context context = button.getContext();
        final boolean light = TintUtil.isLightSurface(context, android.R.attr.colorBackground);
        final LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Dips.DP_6, 0, Dips.DP_6);
        final GradientDrawable sheet = new GradientDrawable();
        sheet.setColor(light ? Color.WHITE : Color.parseColor("#263238"));
        sheet.setCornerRadius(Dips.dpToPx(16));
        // The widths scroll where they do not all fit; the sheet's round clips the rows
        final ScrollView scroll = new ScrollView(context);
        scroll.setBackground(sheet);
        scroll.setClipToOutline(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                        ViewGroup.LayoutParams.WRAP_CONTENT));

        final int sheetWidth = Dips.dpToPx(150);
        final PopupWindow popup = new PopupWindow(scroll, sheetWidth, LinearLayout.LayoutParams.WRAP_CONTENT, true);
        popup.setElevation(Dips.DP_8);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

        // The solid widths, then the same dotted
        for (final boolean dashed : new boolean[]{false, true})
        for (final float width : AppState.DRAW_WIDTHS) {
            final LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Dips.dpToPx(16), 0, Dips.dpToPx(20), 0);
            if (width == AppState.get().editLineWidth && dashed == AppState.get().editLineDashed) {
                row.setBackgroundColor(light ? Color.parseColor("#1F000000") : Color.parseColor("#26FFFFFF"));
            }
            final View line = new View(context);
            line.setBackground(lineSample(Color.parseColor(AppState.get().drawColor), dashed));
            // The width as a number before the line drawn that thick
            final String number = width == Math.round(width) ? String.valueOf(Math.round(width)) : String.valueOf(width);
            final TextView label = new TextView(context);
            label.setText(number);
            label.setTextSize(14);
            label.setTextColor(light ? Color.parseColor("#DE000000") : Color.WHITE);
            label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.addView(label, new LinearLayout.LayoutParams(Dips.dpToPx(36), LinearLayout.LayoutParams.WRAP_CONTENT));
            row.addView(line, new LinearLayout.LayoutParams(0, drawWidthPx(width), 1));
            row.setContentDescription(number);
            pressable(row, 0);
            row.setOnClickListener(v -> {
                AppState.get().editLineWidth = width;
                AppState.get().editLineDashed = dashed;
                updatePen.run();
                popup.dismiss();
            });
            list.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Dips.dpToPx(44)));
        }
        // Its right edge on the button's, as the button stands at the panel's end; under the
        // button, or over it where the button stands low - the docked panel is at the foot.
        // Where neither side has room for all the widths, the sheet takes the larger side and
        // scrolls, so the thin ones stay reachable on a short screen.
        list.measure(View.MeasureSpec.makeMeasureSpec(sheetWidth, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int fullHeight = list.getMeasuredHeight();
        final int[] at = new int[2];
        button.getLocationOnScreen(at);
        final int screenHeight = button.getRootView().getHeight();
        final int below = Math.max(0, screenHeight - (at[1] + button.getHeight()));
        final int above = Math.max(0, at[1]);
        final boolean up = below < fullHeight && above > below;
        final int room = up ? above : below;
        final int height = fullHeight <= room ? fullHeight : Math.max(Dips.dpToPx(44), room - Dips.DP_6);
        popup.setHeight(height);
        popup.showAsDropDown(button, button.getWidth() - sheetWidth,
                             up ? -(button.getHeight() + height) : 0);
    }

    /**
     * A line across its bounds, as thick as they are high, with round ends - and dotted as the
     * pen dots it: {@link StrokeDash}'s dash and gap, in widths.
     */
    private static Drawable lineSample(final int color, final boolean dashed) {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override public void draw(Canvas canvas) {
                final Rect b = getBounds();
                final float h = b.height();
                paint.setColor(color);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(h);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setPathEffect(dashed ? new DashPathEffect(new float[]{StrokeDash.DASH * h, StrokeDash.GAP * h}, 0) : null);
                final float y = b.exactCenterY();
                canvas.drawLine(b.left + h / 2, y, b.right - h / 2, y, paint);
            }

            @Override public void setAlpha(int alpha) {
                paint.setAlpha(alpha);
            }

            @Override public void setColorFilter(ColorFilter filter) {
                paint.setColorFilter(filter);
            }

            @Override public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        };
    }

    /** A width as the pen draws it on screen, thin enough to tell the half and three-quarter steps. */
    private static int drawWidthPx(float width) {
        return Math.max(1, Math.round(Dips.dpToPx(2) * width));
    }

    /** The width of the panel nearest a width chosen before the panel had only these. */
    private static float nearestDrawWidth(float width) {
        float nearest = AppState.DRAW_WIDTHS.get(0);
        for (float w : AppState.DRAW_WIDTHS) {
            if (Math.abs(w - width) < Math.abs(nearest - width)) {
                nearest = w;
            }
        }
        return nearest;
    }
}
