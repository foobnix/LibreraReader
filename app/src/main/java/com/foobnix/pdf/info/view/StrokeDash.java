package com.foobnix.pdf.info.view;

import android.graphics.PointF;

import java.util.ArrayList;
import java.util.List;

/**
 * A dotted line as the lines of its dashes: each dash a stroke of its own, so the page keeps it
 * as plain ink - every reader draws it the same, and it is drawn the same after reopening.
 * <p>
 * Drawn with round ends, a dash of {@link #DASH} widths shows as a short pill and a gap of
 * {@link #GAP} widths as one width of paper between two of them.
 * <p>
 * A free line takes the pattern from its start on, round its bends. A figure - line, arrow,
 * rectangle, star - fits it to each side, so every side starts and ends with half a dash: the two
 * halves meet at the corner as one dash bent round it, and no corner falls in a gap.
 */
public final class StrokeDash {

    public static final float DASH = 1f;
    public static final float GAP = 2f;

    private StrokeDash() {
    }

    /**
     * The dashes of a line drawn this wide, in the line's own units.
     *
     * @param corners true for a figure: the pattern fitted to each side, solid at the corners
     */
    public static List<List<PointF>> dash(final List<PointF> line, final float width, final boolean corners) {
        final List<List<PointF>> dashes = new ArrayList<List<PointF>>();
        final int n = line.size();
        final float w = Math.max(width, 0.01f);
        final float d = DASH * w;
        final float g = GAP * w;
        final float[] at = new float[n];
        for (int i = 1; i < n; i++) {
            at[i] = at[i - 1] + length(line.get(i - 1), line.get(i));
        }
        final float total = n == 0 ? 0 : at[n - 1];
        // A dot, or a line too short for a gap: drawn as it is
        if (n < 2 || total <= d + g) {
            dashes.add(copy(line));
            return dashes;
        }

        // Where the dashes lie along the line, from its start
        final List<float[]> on = new ArrayList<float[]>();
        if (corners) {
            for (int i = 1; i < n; i++) {
                final float from = at[i - 1];
                final float side = at[i] - from;
                if (side <= 0) {
                    continue;
                }
                // As many whole periods as fit best, stretched or squeezed to the side
                final int periods = Math.max(1, Math.round(side / (d + g)));
                final float scale = side / (periods * (d + g));
                final float sd = d * scale;
                final float sg = g * scale;
                add(on, from, from + sd / 2);
                for (int k = 1; k < periods; k++) {
                    final float start = from + sd / 2 + k * sg + (k - 1) * sd;
                    add(on, start, start + sd);
                }
                add(on, at[i] - sd / 2, at[i]);
            }
        } else {
            for (float start = 0; start < total; start += d + g) {
                add(on, start, Math.min(start + d, total));
            }
        }

        for (float[] span : on) {
            dashes.add(piece(line, at, span[0], span[1]));
        }
        // A closed figure: the half dash it ends with and the one it starts with are one corner
        if (corners && dashes.size() > 1 && line.get(0).equals(line.get(n - 1).x, line.get(n - 1).y)
                && on.get(0)[0] <= 0 && on.get(on.size() - 1)[1] >= total) {
            final List<PointF> last = dashes.remove(dashes.size() - 1);
            last.remove(last.size() - 1);
            last.addAll(dashes.get(0));
            dashes.set(0, last);
        }
        return dashes;
    }

    /** Each line of a stroke dashed, as {@link #dash} does one. */
    public static List<List<PointF>> dashAll(final List<List<PointF>> lines, final float width, final boolean corners) {
        final List<List<PointF>> dashes = new ArrayList<List<PointF>>();
        for (List<PointF> line : lines) {
            dashes.addAll(dash(line, width, corners));
        }
        return dashes;
    }

    /** A dash from..to, run on into the one before it where the two meet at a corner. */
    private static void add(final List<float[]> on, final float from, final float to) {
        if (!on.isEmpty()) {
            final float[] last = on.get(on.size() - 1);
            if (from <= last[1] + 0.001f) {
                last[1] = Math.max(last[1], to);
                return;
            }
        }
        on.add(new float[]{from, to});
    }

    /** The part of the line from..to along it, with the corners it goes round. */
    private static List<PointF> piece(final List<PointF> line, final float[] at, final float from, final float to) {
        final List<PointF> out = new ArrayList<PointF>();
        out.add(point(line, at, from));
        for (int i = 0; i < line.size(); i++) {
            if (at[i] > from && at[i] < to) {
                final PointF p = line.get(i);
                out.add(new PointF(p.x, p.y));
            }
        }
        out.add(point(line, at, to));
        return out;
    }

    private static PointF point(final List<PointF> line, final float[] at, final float s) {
        for (int i = 1; i < line.size(); i++) {
            if (s <= at[i] || i == line.size() - 1) {
                final PointF a = line.get(i - 1);
                final PointF b = line.get(i);
                final float side = at[i] - at[i - 1];
                final float t = side <= 0 ? 0 : Math.max(0, Math.min(1, (s - at[i - 1]) / side));
                return new PointF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t);
            }
        }
        final PointF p = line.get(0);
        return new PointF(p.x, p.y);
    }

    private static float length(final PointF a, final PointF b) {
        return (float) Math.hypot(b.x - a.x, b.y - a.y);
    }

    private static List<PointF> copy(final List<PointF> line) {
        final List<PointF> out = new ArrayList<PointF>();
        for (PointF p : line) {
            out.add(new PointF(p.x, p.y));
        }
        return out;
    }
}
