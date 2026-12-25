package dev.waymark.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns vector icons into anti-aliased rectangles. Coordinates of the primitives are
 * in [-1, 1] with y pointing down. Results are cached per shape and pixel size.
 */
public final class ShapeRaster {
	/** alpha is 1..16 (16 = opaque). */
	public record Rect(int x, int y, int width, int height, int alpha) { }

	private record Primitive(boolean add, double cx, double cy, double radius, double[] polygon) {
		boolean contains(double x, double y) {
			if (polygon == null) return (x - cx) * (x - cx) + (y - cy) * (y - cy) <= radius * radius;
			boolean inside = false;
			for (int i = 0, j = polygon.length - 2; i < polygon.length; j = i, i += 2) {
				double xi = polygon[i], yi = polygon[i + 1], xj = polygon[j], yj = polygon[j + 1];
				if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside;
			}
			return inside;
		}
	}

	private static Primitive poly(double... p) { return new Primitive(true, 0, 0, 0, p); }
	private static Primitive cut(double... p) { return new Primitive(false, 0, 0, 0, p); }
	private static Primitive circle(double x, double y, double r) { return new Primitive(true, x, y, r, null); }
	private static Primitive hole(double x, double y, double r) { return new Primitive(false, x, y, r, null); }

	private static List<Primitive> primitives(Shape shape) {
		return switch (shape) {
			case DIAMOND -> List.of(poly(0, -1, .82, 0, 0, 1, -.82, 0), cut(0, -.42, .34, 0, 0, .42, -.34, 0));
			case CIRCLE -> List.of(circle(0, 0, .95), hole(0, 0, .58), circle(0, 0, .28));
			case SHIELD -> List.of(poly(0, -1, .85, -.68, .75, .25, .45, .68, 0, 1, -.45, .68, -.75, .25, -.85, -.68),
					cut(-.13, -.55, .13, -.55, .13, .5, -.13, .5));
			case SKULL -> List.of(circle(0, -.18, .8), poly(-.48, .3, .48, .3, .48, .95, -.48, .95),
					hole(-.32, -.12, .22), hole(.32, -.12, .22), cut(0, .12, .13, .38, -.13, .38),
					cut(-.2, .65, -.08, .65, -.08, .96, -.2, .96), cut(.08, .65, .2, .65, .2, .96, .08, .96));
			case STAR -> List.of(poly(0, -1, .24, -.32, .95, -.31, .38, .12, .59, .81, 0, .4,
					-.59, .81, -.38, .12, -.95, -.31, -.24, -.32));
			case FLAG -> List.of(poly(-.72, -1, -.52, -1, -.52, 1, -.72, 1),
					poly(-.52, -.92, .9, -.55, .45, -.25, .9, .15, -.52, .15));
			case CHEST -> List.of(poly(-.92, -.45, -.7, -.75, .7, -.75, .92, -.45, .92, .75, -.92, .75),
					cut(-.92, -.18, .92, -.18, .92, -.02, -.92, -.02), poly(-.17, -.3, .17, -.3, .17, .2, -.17, .2));
			case SWORD -> List.of(poly(.95, -.95, .9, -.5, -.18, .58, -.58, .18, .5, -.9),
					poly(-.72, -.02, .02, .72, -.14, .9, -.9, .14),
					poly(-.62, .4, -.4, .62, -.72, .94, -.94, .72), circle(-.82, .82, .17));
			case PICKAXE -> List.of(poly(-.62, -.9, -.1, -1, .5, -.78, .78, -.5, 1, .1, .9, .62,
							.66, .02, .3, -.36, -.02, -.62),
					poly(.3, -.48, .48, -.3, -.7, .9, -.9, .7));
			case HOUSE -> List.of(poly(0, -1, 1, -.08, .72, -.08, .72, .9, -.72, .9, -.72, -.08, -1, -.08),
					cut(-.2, .28, .2, .28, .2, .9, -.2, .9));
			case PORTAL -> List.of(poly(-.72, -1, .72, -1, .72, 1, -.72, 1), cut(-.42, -.7, .42, -.7, .42, .7, -.42, .7),
					poly(-.06, -.45, .22, -.12, .06, .08, .22, .3, -.06, .48, -.24, .12, -.06, -.08, -.2, -.26));
		};
	}

	private static final Map<Integer, List<Rect>> CACHE = new HashMap<>();

	/** Rectangles covering a size x size pixel box with origin at its top-left corner. */
	public static List<Rect> get(Shape shape, int size) {
		int n = Math.max(4, Math.min(192, size));
		return CACHE.computeIfAbsent(shape.ordinal() << 10 | n, k -> rasterize(primitives(shape), n));
	}

	private static List<Rect> rasterize(List<Primitive> primitives, int n) {
		List<Rect> done = new ArrayList<>();
		Map<Long, Rect> open = new HashMap<>(); // runs that may extend downwards
		for (int y = 0; y < n; y++) {
			Map<Long, Rect> next = new HashMap<>();
			int start = 0;
			int current = 0;
			for (int x = 0; x <= n; x++) {
				int alpha = x < n ? coverage(primitives, x, y, n) : 0;
				if (alpha == current) continue;
				if (current > 0) {
					long key = ((long) start << 32) | ((long) (x - start) << 8) | current;
					Rect above = open.remove(key);
					next.put(key, above == null
							? new Rect(start, y, x - start, 1, current)
							: new Rect(above.x(), above.y(), above.width(), above.height() + 1, current));
				}
				start = x;
				current = alpha;
			}
			done.addAll(open.values());
			open = next;
		}
		done.addAll(open.values());
		return List.copyOf(done);
	}

	private static int coverage(List<Primitive> primitives, int x, int y, int n) {
		int hits = 0;
		for (int sy = 0; sy < 4; sy++) {
			for (int sx = 0; sx < 4; sx++) {
				double u = (x + (sx + .5) / 4) / n * 2 - 1;
				double v = (y + (sy + .5) / 4) / n * 2 - 1;
				boolean inside = false;
				for (Primitive p : primitives) {
					if (inside != p.add() && p.contains(u, v)) inside = p.add();
				}
				if (inside) hits++;
			}
		}
		return hits;
	}
}
