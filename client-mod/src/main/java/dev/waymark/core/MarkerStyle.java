package dev.waymark.core;

/** Visual settings of one marker category. Mutable, serialized by Gson. */
public final class MarkerStyle {
	public int color = 0xFFFFFF;
	public float opacity = 1f;
	public Shape shape = Shape.DIAMOND;
	public int size = 14;
	public boolean distanceScale = true;
	public float minScale = 0.55f;
	public int minDistance = 0;
	public int maxDistance = 0; // 0 = unlimited
	public int nearFade = 3;
	public boolean showName = true;
	public boolean showMeters = true;
	public boolean showAuthor = true;
	public boolean showCoords = false;
	public boolean showTimer = true;
	public boolean beam = false;
	public boolean pulse = false;
	public boolean dimOffCenter = true;
	public boolean edgeIndicator = true;
	public boolean sound = true;
	public float volume = 0.6f;

	public MarkerStyle() { }

	public MarkerStyle(int color, Shape shape) {
		this.color = color;
		this.shape = shape;
	}

	public MarkerStyle copy() {
		MarkerStyle s = new MarkerStyle();
		s.copyFrom(this);
		return s;
	}

	public void copyFrom(MarkerStyle o) {
		color = o.color; opacity = o.opacity; shape = o.shape; size = o.size;
		distanceScale = o.distanceScale; minScale = o.minScale;
		minDistance = o.minDistance; maxDistance = o.maxDistance; nearFade = o.nearFade;
		showName = o.showName; showMeters = o.showMeters; showAuthor = o.showAuthor;
		showCoords = o.showCoords; showTimer = o.showTimer;
		beam = o.beam; pulse = o.pulse; dimOffCenter = o.dimOffCenter;
		edgeIndicator = o.edgeIndicator; sound = o.sound; volume = o.volume;
	}

	public MarkerStyle sanitize() {
		color &= 0xFFFFFF;
		opacity = clamp(opacity, 0.1f, 1f, 1f);
		if (shape == null) shape = Shape.DIAMOND;
		size = Math.max(6, Math.min(40, size));
		minScale = clamp(minScale, 0.2f, 1f, 0.55f);
		minDistance = Math.max(0, Math.min(10_000, minDistance));
		maxDistance = Math.max(0, Math.min(100_000, maxDistance));
		nearFade = Math.max(0, Math.min(64, nearFade));
		volume = clamp(volume, 0f, 1f, 0.6f);
		return this;
	}

	private static float clamp(float v, float min, float max, float fallback) {
		return Float.isFinite(v) ? Math.max(min, Math.min(max, v)) : fallback;
	}

	/** Parses "#RRGGBB" or "RRGGBB"; returns -1 if invalid. */
	public static int parseHex(String text) {
		if (text == null) return -1;
		String t = text.startsWith("#") ? text.substring(1) : text;
		if (!t.matches("[0-9a-fA-F]{6}")) return -1;
		return Integer.parseInt(t, 16);
	}
}
