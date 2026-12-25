package dev.waymark.core;

/** World-to-screen math. The matrix is projection * view rotation, column-major. */
public final class Projector {
	private static final double NEAR_W = 0.05;

	public final float[] matrix = new float[16];

	/** Mutable result, reused to avoid per-frame garbage. */
	public static final class Point {
		public double x;
		public double y;
		public boolean onScreen;
	}

	private double cx(double x, double y, double z) { return matrix[0] * x + matrix[4] * y + matrix[8] * z + matrix[12]; }
	private double cy(double x, double y, double z) { return matrix[1] * x + matrix[5] * y + matrix[9] * z + matrix[13]; }
	private double cw(double x, double y, double z) { return matrix[3] * x + matrix[7] * y + matrix[11] * z + matrix[15]; }

	/**
	 * Projects a camera-relative position. Off-screen and behind-camera points are
	 * clamped to a rectangle {@code margin} pixels inside the screen.
	 */
	public void project(double x, double y, double z, int width, int height, double margin, Point out) {
		double w = cw(x, y, z);
		double px = cx(x, y, z);
		double py = cy(x, y, z);
		if (w > NEAR_W) {
			out.x = (px / w + 1) * 0.5 * width;
			out.y = (1 - py / w) * 0.5 * height;
			out.onScreen = out.x >= 0 && out.x <= width && out.y >= 0 && out.y <= height;
			if (out.onScreen) return;
		} else {
			out.onScreen = false;
		}
		// Direction from the screen center. Clip-space x/y keep their sign behind the camera.
		double dx = px * width;
		double dy = -py * height;
		if (Math.abs(dx) < 1e-6 && Math.abs(dy) < 1e-6) dy = 1;
		double halfW = Math.max(1, width / 2.0 - margin);
		double halfH = Math.max(1, height / 2.0 - margin);
		double k = Math.min(halfW / Math.max(Math.abs(dx), 1e-9), halfH / Math.max(Math.abs(dy), 1e-9));
		out.x = width / 2.0 + dx * k;
		out.y = height / 2.0 + dy * k;
	}

	/**
	 * Projects a camera-relative segment into {x1, y1, x2, y2}, clipped against the
	 * near plane and the screen. Returns false if nothing is visible.
	 */
	public boolean segment(double ax, double ay, double az, double bx, double by, double bz,
			int width, int height, double[] out) {
		double aw = cw(ax, ay, az);
		double bw = cw(bx, by, bz);
		if (aw <= NEAR_W && bw <= NEAR_W) return false;
		if (aw <= NEAR_W) {
			double t = (NEAR_W - aw) / (bw - aw);
			ax += (bx - ax) * t; ay += (by - ay) * t; az += (bz - az) * t;
			aw = NEAR_W;
		} else if (bw <= NEAR_W) {
			double t = (NEAR_W - bw) / (aw - bw);
			bx += (ax - bx) * t; by += (ay - by) * t; bz += (az - bz) * t;
			bw = NEAR_W;
		}
		out[0] = (cx(ax, ay, az) / aw + 1) * 0.5 * width;
		out[1] = (1 - cy(ax, ay, az) / aw) * 0.5 * height;
		out[2] = (cx(bx, by, bz) / bw + 1) * 0.5 * width;
		out[3] = (1 - cy(bx, by, bz) / bw) * 0.5 * height;
		return clip(out, width, height);
	}

	/** Liang-Barsky clipping against the screen rectangle. */
	private static boolean clip(double[] s, int width, int height) {
		double x = s[0], y = s[1], dx = s[2] - x, dy = s[3] - y;
		double t0 = 0, t1 = 1;
		double[] p = {-dx, dx, -dy, dy};
		double[] q = {x, width - x, y, height - y};
		for (int i = 0; i < 4; i++) {
			if (p[i] == 0) {
				if (q[i] < 0) return false;
				continue;
			}
			double r = q[i] / p[i];
			if (p[i] < 0) t0 = Math.max(t0, r);
			else t1 = Math.min(t1, r);
		}
		if (t0 > t1) return false;
		s[0] = x + dx * t0;
		s[1] = y + dy * t0;
		s[2] = x + dx * t1;
		s[3] = y + dy * t1;
		return true;
	}
}
