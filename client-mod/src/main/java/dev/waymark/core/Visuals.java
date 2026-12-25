package dev.waymark.core;

/** Alpha, scale and easing rules shared by the HUD and the style preview. */
public final class Visuals {
	private Visuals() { }

	public static double smooth(double edge0, double edge1, double v) {
		if (edge1 <= edge0) return v < edge0 ? 0 : 1;
		double t = Math.max(0, Math.min(1, (v - edge0) / (edge1 - edge0)));
		return t * t * (3 - 2 * t);
	}

	public static double easeOutBack(double t) {
		t = Math.max(0, Math.min(1, t)) - 1;
		return 1 + 2.70158 * t * t * t + 1.70158 * t * t;
	}

	/** 0 when the marker must not be drawn at this distance. */
	public static double distanceAlpha(MarkerStyle s, double distance) {
		if (s.minDistance > 0 && distance < s.minDistance) return 0;
		if (s.maxDistance > 0 && distance > s.maxDistance) return 0;
		double alpha = 1;
		if (s.nearFade > 0) alpha *= smooth(s.nearFade * 0.6, s.nearFade, distance);
		if (s.maxDistance > 0) alpha *= 1 - smooth(s.maxDistance * 0.9, s.maxDistance, distance);
		return alpha;
	}

	public static double distanceScale(MarkerStyle s, double distance) {
		if (!s.distanceScale) return 1;
		return Math.max(s.minScale, Math.min(1, Math.sqrt(24 / Math.max(distance, 1))));
	}

	/** Dims markers far from the crosshair. */
	public static double focusAlpha(MarkerStyle s, double x, double y, int width, int height) {
		if (!s.dimOffCenter) return 1;
		double d = Math.hypot(x - width / 2.0, y - height / 2.0) / Math.max(1, Math.min(width, height));
		return 1 - 0.55 * smooth(0.12, 0.55, d);
	}

	public static int argb(int rgb, double alpha) {
		int a = (int) Math.round(Math.max(0, Math.min(1, alpha)) * 255);
		return (a << 24) | (rgb & 0xFFFFFF);
	}
}
