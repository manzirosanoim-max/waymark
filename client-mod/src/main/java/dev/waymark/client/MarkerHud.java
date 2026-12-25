package dev.waymark.client;

import dev.waymark.core.Marker;
import dev.waymark.core.MarkerStyle;
import dev.waymark.core.Projector;
import dev.waymark.core.Visuals;
import dev.waymark.core.Waypoint;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Draws all markers on the HUD from the camera of the current frame, so walls never hide them. */
final class MarkerHud {
	private static final int MAX_DRAWN = 64;
	private static final long APPEAR_MS = 280;
	private static final long FADE_MS = 300;

	/** Animation state and last known data of one marker. */
	private static final class Tracked {
		String styleKey;
		String name;
		String author;
		double x, y, z;
		String entity;
		long appeared;
		long expires;
		long seen;
		long removed;
		double distance;
	}

	private final WaymarkClient mod;
	private final Map<String, Tracked> tracked = new HashMap<>();
	private final List<Tracked> order = new ArrayList<>();
	private final Map<String, Entity> entities = new HashMap<>();
	private final Projector projector = new Projector();
	private final Projector.Point point = new Projector.Point();
	private final double[] segment = new double[4];
	private final Matrix4f matrix = new Matrix4f();
	private double cameraX, cameraY, cameraZ;
	private boolean hasCamera;
	private long frame;

	MarkerHud(WaymarkClient mod) {
		this.mod = mod;
	}

	void clear() {
		tracked.clear();
		entities.clear();
		hasCamera = false;
	}

	void captureCamera(CameraRenderState camera) {
		matrix.set(camera.projectionMatrix).mul(camera.viewRotationMatrix).get(projector.matrix);
		cameraX = camera.pos.x;
		cameraY = camera.pos.y;
		cameraZ = camera.pos.z;
		hasCamera = true;
	}

	private Tracked track(String id, long now) {
		Tracked t = tracked.get(id);
		if (t == null) {
			t = new Tracked();
			t.appeared = now;
			tracked.put(id, t);
		}
		t.seen = frame;
		t.removed = 0;
		return t;
	}

	private void collect(long now) {
		frame++;
		boolean needEntities = false;
		for (Marker m : mod.session.markers().values()) {
			Tracked t = track(m.id, now);
			t.styleKey = m.styleKey();
			t.name = m.name.isEmpty() && !m.waypoint ? Component.translatable(m.type.key()).getString() : m.name;
			t.author = m.ownerName;
			t.x = m.x;
			t.y = m.y;
			t.z = m.z;
			t.entity = m.entity;
			t.expires = m.expires;
			needEntities |= m.entity != null;
		}
		for (Waypoint w : mod.currentWaypoints()) {
			if (!w.visible) continue;
			Tracked t = track(w.id, now);
			t.styleKey = "WAYPOINT";
			t.name = w.name;
			t.author = "";
			t.x = w.x;
			t.y = w.y;
			t.z = w.z;
			t.entity = null;
			t.expires = 0;
		}
		entities.clear();
		if (needEntities) {
			for (Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
				entities.put(e.getUUID().toString(), e);
			}
		}
	}

	void extract(GuiGraphicsExtractor g, DeltaTracker delta) {
		Minecraft client = Minecraft.getInstance();
		if (client.level == null || client.player == null || !hasCamera || client.gui.hud.isHidden()) return;
		long now = System.currentTimeMillis();
		collect(now);

		float partial = delta.getGameTimeDeltaPartialTick(false);
		order.clear();
		for (Iterator<Tracked> it = tracked.values().iterator(); it.hasNext(); ) {
			Tracked t = it.next();
			if (t.seen != frame) {
				if (t.removed == 0) t.removed = now;
				if (now - t.removed > FADE_MS) {
					it.remove();
					continue;
				}
			} else if (t.entity != null) {
				Entity e = entities.get(t.entity);
				if (e != null && e.isAlive()) {
					t.x = e.getPosition(partial).x;
					t.y = e.getPosition(partial).y + e.getBbHeight() + 0.3;
					t.z = e.getPosition(partial).z;
				}
			}
			double dx = t.x - cameraX, dy = t.y - cameraY, dz = t.z - cameraZ;
			t.distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
			order.add(t);
		}
		order.sort(Comparator.comparingDouble(t -> t.distance));
		// Far markers first, so near ones end up on top.
		for (int i = Math.min(order.size(), MAX_DRAWN) - 1; i >= 0; i--) draw(g, order.get(i), now);
	}

	private void draw(GuiGraphicsExtractor g, Tracked t, long now) {
		MarkerStyle style = mod.config.style(t.styleKey);
		double alpha = style.opacity * Visuals.distanceAlpha(style, t.distance);
		double pop = Visuals.easeOutBack((now - t.appeared) / (double) APPEAR_MS);
		if (t.removed != 0) alpha *= 1 - Math.min(1, (now - t.removed) / (double) FADE_MS);
		if (t.expires != 0) alpha *= Math.min(1, Math.max(0, (t.expires - now) / 500.0));
		alpha *= Math.min(1, (now - t.appeared) / 120.0);
		if (alpha < 0.02) return;

		int width = g.guiWidth();
		int height = g.guiHeight();
		double rx = t.x - cameraX, ry = t.y - cameraY, rz = t.z - cameraZ;

		if (style.beam) beam(g, style, rx, ry, rz, alpha, width, height);

		projector.project(rx, ry, rz, width, height, 14, point);
		if (!point.onScreen && !style.edgeIndicator) return;

		double scale = Visuals.distanceScale(style, t.distance) * pop;
		if (style.pulse) scale *= 1 + 0.12 * Math.sin(now / 160.0);
		double size = style.size * scale;

		if (!point.onScreen) {
			double a = alpha * 0.9;
			Draw.icon(g, style.shape, point.x, point.y, Math.min(size, 16), Visuals.argb(style.color, a));
			// Small chevron pointing further off screen.
			double angle = Math.atan2(point.y - height / 2.0, point.x - width / 2.0);
			double tipX = point.x + Math.cos(angle) * 12, tipY = point.y + Math.sin(angle) * 12;
			for (int side = -1; side <= 1; side += 2) {
				double back = angle + Math.PI + side * 0.7;
				Draw.line(g, tipX, tipY, tipX + Math.cos(back) * 5, tipY + Math.sin(back) * 5, 1.2, Visuals.argb(style.color, a));
			}
			return;
		}

		alpha *= Visuals.focusAlpha(style, point.x, point.y, width, height);
		Draw.icon(g, style.shape, point.x, point.y, size, Visuals.argb(style.color, alpha));
		labels(g, style, t, point.x, point.y + size / 2 + 3, alpha, now);
	}

	private void beam(GuiGraphicsExtractor g, MarkerStyle style, double x, double y, double z,
			double alpha, int width, int height) {
		int parts = 6;
		double total = 48;
		for (int i = 0; i < parts; i++) {
			double from = y + total * i / parts;
			double to = y + total * (i + 1) / parts;
			if (!projector.segment(x, from, z, x, to, z, width, height, segment)) continue;
			double a = alpha * 0.55 * (1 - i / (double) parts);
			Draw.line(g, segment[0], segment[1], segment[2], segment[3], 2, Visuals.argb(style.color, a));
		}
	}

	private void labels(GuiGraphicsExtractor g, MarkerStyle style, Tracked t, double x, double y, double alpha, long now) {
		int white = Visuals.argb(0xFFFFFF, alpha);
		int muted = Visuals.argb(0xB6BECB, alpha);
		if (style.showName && !t.name.isEmpty()) y = label(g, t.name, x, y, white, alpha);

		String info = "";
		if (style.showMeters) info = Component.translatable("waymark.meters", Math.round(t.distance)).getString();
		if (style.showTimer && t.expires != 0) {
			String timer = Component.translatable("waymark.seconds", Math.max(0, (t.expires - now + 999) / 1000)).getString();
			info = info.isEmpty() ? timer : info + " · " + timer;
		}
		if (!info.isEmpty()) y = label(g, info, x, y, muted, alpha);
		if (style.showAuthor && !t.author.isEmpty()) y = label(g, t.author, x, y, Visuals.argb(style.color, alpha), alpha);
		if (style.showCoords) {
			label(g, (long) Math.floor(t.x) + " " + (long) Math.floor(t.y) + " " + (long) Math.floor(t.z), x, y, muted, alpha);
		}
	}

	private static double label(GuiGraphicsExtractor g, String text, double cx, double y, int color, double alpha) {
		int w = Draw.width(text);
		Draw.round(g, cx - w / 2.0 - 3, y - 1, w + 6, 11, 3, Visuals.argb(0x0C0E12, alpha * 0.6));
		Draw.centered(g, text, cx, y + 1, color);
		return y + 12;
	}
}
