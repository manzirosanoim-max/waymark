package dev.waymark.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.waymark.core.Marker;
import dev.waymark.core.MarkerStyle;
import dev.waymark.core.ModConfig;
import dev.waymark.core.PingType;
import dev.waymark.core.RelayClient;
import dev.waymark.core.Session;
import dev.waymark.core.Shape;
import dev.waymark.core.Visuals;
import dev.waymark.core.Waypoint;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleConsumer;

/**
 * The flat menu. Controls are immediate-mode: every frame draws them and records their
 * hit areas; only text fields are vanilla widgets.
 */
final class MenuScreen extends Screen {
	private static final int ACCENT = 0x5B9DFF;
	private static final int TEXT = 0xFFE8ECF2;
	private static final int MUTED = 0xFF8C96A6;
	private static final int STROKE = 0xFF2C333F;
	private static final int[] PALETTE = {0xFFFFFF, 0x4DC3FF, 0x5B7CFF, 0xB07CFF, 0xFF6AD5, 0xFF4D5E,
			0xFF8A3D, 0xFFC83D, 0xD7F04A, 0x4DE38A, 0x35E0D0, 0x9AA5B5};
	private static final String[] TABS = {"party", "waypoints", "style", "network"};
	private static final String[] CATEGORIES = {"NORMAL", "ENEMY", "LOOT", "GATHER", ModConfig.WAYPOINT_STYLE};

	/** Remembered between openings. */
	private static int tab;
	private static int category;

	private record Hit(double x, double y, double w, double h, Runnable click, DoubleConsumer drag) {
		boolean contains(double mx, double my) {
			return mx >= x && my >= y && mx < x + w && my < y + h;
		}
	}

	/** A text field and the frame drawn around it. */
	private record Field(EditBox box, int x, int y, int w) { }

	private final WaymarkClient mod;
	private final List<Hit> hits = new ArrayList<>();
	private final List<Field> fields = new ArrayList<>();
	private final Map<String, Float> animation = new HashMap<>();
	private final Map<String, String> drafts = new HashMap<>();
	private final long opened = System.currentTimeMillis();
	private int left, top, panelW, panelH, bodyX, bodyY, bodyW, bodyH;
	private double scroll, scrollTarget, maxScroll;
	private double mouseXNow, mouseYNow;
	private float frameStep = 0.3f;
	private long lastFrame;
	private Hit dragging;
	private KeyMapping binding;
	private boolean newShared;

	MenuScreen(WaymarkClient mod) {
		super(Component.translatable("waymark.menu"));
		this.mod = mod;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private static String tr(String key, Object... args) {
		return Component.translatable("waymark." + key, args).getString();
	}

	// ---- layout and text fields ----

	@Override
	protected void init() {
		panelW = Math.min(460, width - 12);
		panelH = Math.min(264, height - 12);
		left = (width - panelW) / 2;
		top = (height - panelH) / 2;
		bodyX = left + 8;
		bodyY = top + 32;
		bodyW = panelW - 16;
		bodyH = panelH - 40;
		fields.clear();
		hits.clear();
		dragging = null;

		int half = (bodyW - 8) / 2;
		switch (TABS[tab]) {
			case "party" -> {
				field("code", bodyX, bodyY + 16, half - 72, 12, "hint.code", "");
				field("target", bodyX + half + 8, bodyY + 16, half - 72, 36, "hint.target", "");
			}
			case "waypoints" -> {
				int coord = Math.max(36, (bodyW - 150) / 5);
				field("name", bodyX, bodyY, bodyW - coord * 3 - 72, 48, "hint.name", "");
				int x = bodyX + bodyW - coord * 3 - 68;
				field("x", x, bodyY, coord, 10, "X", null);
				field("y", x + coord + 3, bodyY, coord, 10, "Y", null);
				field("z", x + coord * 2 + 6, bodyY, coord, 10, "Z", null);
				if (drafts.getOrDefault("x", "").isEmpty()) fillHere();
			}
			case "style" -> {
				int previewW = previewWidth();
				int boxW = (bodyW - previewW - 8 - 8) / 2;
				field("hex", bodyX, bodyY + bodyH - 18, Math.min(80, boxW), 7, "#RRGGBB",
						String.format("#%06X", style().color));
				field("preset", bodyX + Math.min(80, boxW) + 6, bodyY + bodyH - 18, Math.min(120, boxW), 24, "hint.preset", "");
			}
			default -> {
				field("url", bodyX, bodyY + 12, bodyW - 90, 200, ModConfig.DEFAULT_URL, mod.config.relayUrl);
				field("server", bodyX, bodyY + 44, bodyW - 90, 128, "hint.server", mod.config.serverId);
			}
		}
	}

	private void field(String key, int x, int y, int w, int maxLength, String hint, String initial) {
		EditBox box = new EditBox(font, x + 5, y + 5, w - 10, 10, Component.literal(key));
		box.setBordered(false);
		box.setMaxLength(maxLength);
		box.setHint(Component.literal(hint.startsWith("hint.") ? tr(hint) : hint).withStyle(s -> s.withColor(0x667080)));
		box.setValue(drafts.getOrDefault(key, initial == null ? "" : initial));
		box.setResponder(value -> {
			drafts.put(key, value);
			if (key.equals("hex")) {
				int color = MarkerStyle.parseHex(value);
				if (color >= 0) {
					style().color = color;
					mod.configChanged();
				}
			}
		});
		addRenderableWidget(box);
		fields.add(new Field(box, x, y, w));
	}

	private void setField(String key, String value) {
		drafts.put(key, value);
		for (Field f : fields) {
			if (f.box.getMessage().getString().equals(key)) f.box.setValue(value);
		}
	}

	private String draft(String key) {
		return drafts.getOrDefault(key, "").trim();
	}

	private void switchTab(int next) {
		tab = next;
		scroll = scrollTarget = 0;
		drafts.clear();
		binding = null;
		animation.remove("tabSlide");
		rebuildWidgets();
	}

	private MarkerStyle style() {
		return mod.config.style(CATEGORIES[category]);
	}

	private int previewWidth() {
		return Math.max(96, Math.min(150, bodyW / 3));
	}

	// ---- immediate-mode controls ----

	private float ease(String key, boolean on) {
		float v = animation.getOrDefault(key, on ? 1f : 0f);
		v += ((on ? 1f : 0f) - v) * frameStep;
		animation.put(key, v);
		return v;
	}

	private static int mix(int a, int b, float t) {
		int out = 0;
		for (int shift = 0; shift <= 24; shift += 8) {
			int ca = a >>> shift & 255, cb = b >>> shift & 255;
			out |= Math.round(ca + (cb - ca) * t) << shift;
		}
		return out;
	}

	private boolean hovered(double x, double y, double w, double h) {
		return mouseXNow >= x && mouseYNow >= y && mouseXNow < x + w && mouseYNow < y + h;
	}

	private boolean inClip(double y, double h) {
		return y >= bodyY - 1 && y + h <= bodyY + bodyH + 1;
	}

	/** Controls of a scrolled list must not react to clicks outside its viewport. */
	private void trimHits(int from, double top, double bottom) {
		hits.subList(from, hits.size()).removeIf(h -> h.y + h.h / 2 < top || h.y + h.h / 2 > bottom);
	}

	private void hit(double x, double y, double w, double h, Runnable click) {
		hits.add(new Hit(x, y, w, h, click, null));
	}

	private void button(GuiGraphicsExtractor g, String id, String label, double x, double y, double w, boolean active, Runnable action) {
		float h = ease(id, hovered(x, y, w, 18));
		int fill = active ? mix(0xFF23406B, 0xFF2C508A, h) : mix(0xFF1A1E27, 0xFF262C38, h);
		Draw.panel(g, x, y, w, 18, 5, fill, active ? 0xFF000000 | ACCENT : STROKE);
		Draw.centered(g, Draw.fit(label, (int) w - 6), x + w / 2, y + 5, TEXT);
		hit(x, y, w, 18, action);
	}

	private void toggle(GuiGraphicsExtractor g, String id, String label, double x, double y, double w, boolean value, Runnable action) {
		float t = ease(id, value);
		Draw.text(g, Draw.fit(label, (int) w - 26), x, y + 3, TEXT);
		double sx = x + w - 22;
		Draw.round(g, sx, y + 1, 20, 11, 5.5, mix(0xFF2C333F, 0xFF000000 | ACCENT, t));
		Draw.round(g, sx + 1.5 + 9 * t, y + 2.5, 8, 8, 4, 0xFFFFFFFF);
		hit(x, y, w, 13, action);
	}

	private void slider(GuiGraphicsExtractor g, String label, String shown, double x, double y, double w,
			double min, double max, double value, DoubleConsumer set) {
		Draw.text(g, label, x, y, TEXT);
		Draw.text(g, shown, x + w - Draw.width(shown), y, MUTED);
		double t = Math.max(0, Math.min(1, (value - min) / (max - min)));
		Draw.round(g, x, y + 12, w, 3, 1.5, 0xFF2C333F);
		Draw.round(g, x, y + 12, Math.max(3, w * t), 3, 1.5, 0xFF000000 | ACCENT);
		Draw.round(g, x + (w - 8) * t, y + 9.5, 8, 8, 4, 0xFFFFFFFF);
		DoubleConsumer drag = mx -> {
			set.accept(min + (max - min) * Math.max(0, Math.min(1, (mx - x) / w)));
			mod.configChanged();
		};
		hits.add(new Hit(x - 3, y + 7, w + 6, 13, null, drag));
	}

	private void header(GuiGraphicsExtractor g, String label, double x, double y) {
		Draw.text(g, label, x, y, MUTED);
	}

	// ---- drawing ----

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		double fade = Visuals.smooth(0, 1, (System.currentTimeMillis() - opened) / 160.0);
		g.fill(0, 0, width, height, Visuals.argb(0x05070A, 0.45 * fade));
		Draw.panel(g, left, top, panelW, panelH, 10, 0xF4101319, STROKE);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		long now = System.currentTimeMillis();
		// Frame-rate independent smoothing.
		frameStep = lastFrame == 0 ? 0.3f : (float) (1 - Math.exp(-(now - lastFrame) / 45.0));
		lastFrame = now;
		mouseXNow = mouseX;
		mouseYNow = mouseY;
		hits.clear();
		scroll += (scrollTarget - scroll) * frameStep;

		double tabW = (panelW - 16) / (double) TABS.length;
		float position = animation.getOrDefault("tabPos", (float) tab);
		position += (tab - position) * frameStep;
		animation.put("tabPos", position);
		Draw.round(g, left + 8 + tabW * position + 2, top + 7, tabW - 4, 18, 6, 0xFF222A38);
		for (int i = 0; i < TABS.length; i++) {
			int index = i;
			double x = left + 8 + tabW * i;
			Draw.centered(g, Draw.fit(tr("tab." + TABS[i]), (int) tabW - 6), x + tabW / 2, top + 12, i == tab ? TEXT : MUTED);
			hit(x, top + 7, tabW, 18, () -> {
				if (tab != index) switchTab(index);
			});
		}

		for (Field f : fields) {
			Draw.panel(g, f.x, f.y, f.w, 18, 5, 0xFF171B23, f.box.isFocused() ? 0xFF000000 | ACCENT : STROKE);
		}

		switch (TABS[tab]) {
			case "party" -> party(g);
			case "waypoints" -> waypoints(g);
			case "style" -> styleTab(g);
			default -> network(g);
		}
		super.extractRenderState(g, mouseX, mouseY, delta);
	}

	private void party(GuiGraphicsExtractor g) {
		Session session = mod.session;
		int half = (bodyW - 8) / 2;
		RelayClient.State state = session.relay.state();
		boolean online = session.online();
		int dot = online ? 0xFF4DE38A : state == RelayClient.State.OFF ? 0xFF8C96A6 : 0xFFFFC83D;
		Draw.round(g, bodyX, bodyY + 2, 6, 6, 3, dot);
		Draw.text(g, tr(online ? "status.online" : state == RelayClient.State.OFF ? "status.off" : "status.connecting"),
				bodyX + 10, bodyY + 1, MUTED);

		button(g, "join", tr("party.join"), bodyX + half - 68, bodyY + 16, 68, false, () -> {
			if (!draft("code").isEmpty()) session.join(draft("code"));
		});
		button(g, "invite", tr("party.invite"), bodyX + bodyW - 68, bodyY + 16, 68, false, () -> {
			if (!draft("target").isEmpty()) session.invite(draft("target"));
		});

		int y = bodyY + 42;
		Session.Invite invite = session.invite();
		if (invite != null) {
			Draw.panel(g, bodyX, y, bodyW, 22, 6, 0xFF1B2A44, 0xFF000000 | ACCENT);
			Draw.text(g, Draw.fit(tr("party.invited", invite.from()), bodyW - 90), bodyX + 8, y + 7, TEXT);
			button(g, "accept", tr("party.accept"), bodyX + bodyW - 74, y + 2, 72, true, () -> session.join(invite.code()));
			y += 28;
		}

		Session.Party party = session.party();
		if (party == null) {
			button(g, "create", tr("party.create"), bodyX, y, half, true, session::createParty);
			Draw.text(g, Draw.fit(tr("party.none"), bodyW), bodyX, y + 26, MUTED);
			maxScroll = 0;
			return;
		}
		Draw.text(g, tr("party.code", party.code()), bodyX, y + 5, TEXT);
		button(g, "copy", tr("party.copy"), bodyX + 100, y, 74, false,
				() -> minecraft.keyboardHandler.setClipboard(party.code()));
		button(g, "leave", tr("party.leave"), bodyX + bodyW - 74, y, 74, false, session::leave);
		y += 24;

		int listTop = y;
		int listH = bodyY + bodyH - listTop;
		maxScroll = Math.max(0, party.members().size() * 22 - listH);
		g.enableScissor(bodyX, listTop, bodyX + bodyW, listTop + listH);
		int before = hits.size();
		double row = listTop - scroll;
		for (Session.Member m : party.members()) {
			if (row + 20 > listTop && row < listTop + listH) {
				Draw.panel(g, bodyX, row, bodyW, 20, 5, 0xFF171B23, STROKE);
				Draw.round(g, bodyX + 7, row + 7, 6, 6, 3, !m.online() ? 0xFF5A6272 : m.sameContext() ? 0xFF4DE38A : 0xFFFFC83D);
				String label = m.name() + (m.uuid().equals(party.leader()) ? "  · " + tr("party.leader") : "");
				Draw.text(g, label, bodyX + 18, row + 6, TEXT);
				if (session.isLeader() && !m.uuid().equals(session.self())) {
					button(g, "kick" + m.uuid(), tr("party.kick"), bodyX + bodyW - 52, row + 1, 50, false, () -> session.kick(m.uuid()));
				}
			}
			row += 22;
		}
		g.disableScissor();
		trimHits(before, listTop, listTop + listH);
		scrollTarget = Math.min(scrollTarget, maxScroll);
	}

	private void fillHere() {
		if (minecraft.player == null) return;
		setField("x", String.valueOf((long) Math.floor(minecraft.player.getX())));
		setField("y", String.valueOf((long) Math.floor(minecraft.player.getY())));
		setField("z", String.valueOf((long) Math.floor(minecraft.player.getZ())));
	}

	private void createFromFields() {
		try {
			double x = Double.parseDouble(draft("x").replace(',', '.'));
			double y = Double.parseDouble(draft("y").replace(',', '.'));
			double z = Double.parseDouble(draft("z").replace(',', '.'));
			if (Math.abs(x) > 3e7 || Math.abs(y) > 1e5 || Math.abs(z) > 3e7 || !Double.isFinite(x + y + z)) return;
			// Whole block coordinates point at the block centre.
			if (x == Math.floor(x)) x += 0.5;
			if (z == Math.floor(z)) z += 0.5;
			mod.createWaypoint(draft("name"), x, y, z, newShared);
			setField("name", "");
		} catch (NumberFormatException e) {
			mod.notice("error.coordinates", "");
		}
	}

	private void waypoints(GuiGraphicsExtractor g) {
		button(g, "add", tr("waypoint.create"), bodyX + bodyW - 62, bodyY, 62, true, this::createFromFields);
		button(g, "here", tr("waypoint.here"), bodyX, bodyY + 21, 62, false, this::fillHere);
		button(g, "vis", tr(newShared ? "visibility.party" : "visibility.self"), bodyX + 66, bodyY + 21, 90, newShared,
				() -> newShared = !newShared);

		int listTop = bodyY + 44;
		int listH = bodyY + bodyH - listTop;
		g.enableScissor(bodyX, listTop, bodyX + bodyW, listTop + listH);
		int before = hits.size();
		double row = listTop - scroll;
		double total = 0;

		List<Waypoint> own = mod.currentWaypoints();
		for (Waypoint w : List.copyOf(own)) {
			if (row + 22 > listTop && row < listTop + listH) {
				rowBase(g, row, mod.config.style(ModConfig.WAYPOINT_STYLE), w.name, w.x, w.y, w.z, 190);
				double x = bodyX + bodyW - 186;
				button(g, "s" + w.id, tr(w.shared ? "visibility.party" : "visibility.self"), x, row + 1, 82, w.shared,
						() -> mod.toggleShared(w));
				button(g, "h" + w.id, tr(w.visible ? "waypoint.hide" : "waypoint.show"), x + 85, row + 1, 64, !w.visible, () -> {
					w.visible = !w.visible;
					mod.waypoints.save();
				});
				button(g, "d" + w.id, "×", x + 152, row + 1, 32, false, () -> mod.deleteWaypoint(w));
			}
			row += 22;
			total += 22;
		}

		for (Marker m : List.copyOf(mod.session.markers().values())) {
			if (row + 22 > listTop && row < listTop + listH) {
				String name = m.name.isEmpty() && !m.waypoint ? Component.translatable(m.type.key()).getString() : m.name;
				rowBase(g, row, mod.config.style(m.styleKey()), name + " · " + m.ownerName, m.x, m.y, m.z, 110);
				button(g, "k" + m.id, tr("waypoint.from_ping"), bodyX + bodyW - 104, row + 1, 102, false,
						() -> mod.createWaypoint(name, m.x, m.y, m.z, false));
			}
			row += 22;
			total += 22;
		}
		if (total == 0) Draw.text(g, tr(mod.dimension == null ? "waypoint.no_world" : "waypoint.empty"), bodyX, listTop + 4, MUTED);
		g.disableScissor();
		trimHits(before, listTop, listTop + listH);
		maxScroll = Math.max(0, total - listH);
		scrollTarget = Math.min(scrollTarget, maxScroll);
	}

	private void rowBase(GuiGraphicsExtractor g, double row, MarkerStyle style, String name, double x, double y, double z, int reserved) {
		Draw.panel(g, bodyX, row, bodyW, 20, 5, 0xFF171B23, STROKE);
		Draw.icon(g, style.shape, bodyX + 11, row + 10, 11, 0xFF000000 | style.color);
		String coords = (long) Math.floor(x) + " " + (long) Math.floor(y) + " " + (long) Math.floor(z);
		int space = bodyW - reserved - 26;
		int coordsW = Draw.width(coords) + 8;
		Draw.text(g, Draw.fit(name, Math.max(20, space - coordsW)), bodyX + 22, row + 6, TEXT);
		if (space > coordsW + 40) Draw.text(g, coords, bodyX + 22 + space - coordsW + 8, row + 6, MUTED);
	}

	private void styleTab(GuiGraphicsExtractor g) {
		int previewW = previewWidth();
		int listW = bodyW - previewW - 8;
		double chip = listW / (double) CATEGORIES.length;
		for (int i = 0; i < CATEGORIES.length; i++) {
			int index = i;
			String label = i < PingType.values().length ? Component.translatable(PingType.values()[i].key()).getString() : tr("tab.waypoint_style");
			button(g, "cat" + i, label, bodyX + chip * i, bodyY, chip - 2, i == category, () -> {
				category = index;
				setField("hex", String.format("#%06X", style().color));
			});
		}

		MarkerStyle s = style();
		int listTop = bodyY + 22;
		int listH = bodyH - 44;
		g.enableScissor(bodyX, listTop, bodyX + listW, listTop + listH);
		int before = hits.size();
		double x = bodyX;
		double w = listW - 4;
		double y = listTop - scroll;
		double start = y;

		header(g, tr("style.color"), x, y);
		y += 11;
		double swatch = Math.min(18, w / PALETTE.length);
		for (int i = 0; i < PALETTE.length; i++) {
			int color = PALETTE[i];
			double sx = x + i * swatch;
			if (s.color == color) Draw.round(g, sx, y, swatch - 2, swatch - 2, 5, 0xFFFFFFFF);
			Draw.round(g, sx + 1.5, y + 1.5, swatch - 5, swatch - 5, 4, 0xFF000000 | color);
			hit(sx, y, swatch, swatch, () -> {
				s.color = color;
				setField("hex", String.format("#%06X", color));
				mod.configChanged();
			});
		}
		y += swatch + 4;

		header(g, tr("style.shape"), x, y);
		y += 11;
		int perRow = Math.max(1, (int) (w / 22));
		Shape[] shapes = Shape.values();
		for (int i = 0; i < shapes.length; i++) {
			Shape shape = shapes[i];
			double sx = x + (i % perRow) * 22, sy = y + (i / perRow) * 22;
			Draw.panel(g, sx, sy, 20, 20, 5, s.shape == shape ? 0xFF23406B : 0xFF171B23, s.shape == shape ? 0xFF000000 | ACCENT : STROKE);
			Draw.icon(g, shape, sx + 10, sy + 10, 13, 0xFF000000 | s.color);
			hit(sx, sy, 20, 20, () -> {
				s.shape = shape;
				mod.configChanged();
			});
		}
		y += ((shapes.length - 1) / perRow + 1) * 22 + 4;

		slider(g, tr("style.opacity"), Math.round(s.opacity * 100) + "%", x, y, w, 0.1, 1, s.opacity, v -> s.opacity = (float) v);
		y += 23;
		slider(g, tr("style.size"), String.valueOf(s.size), x, y, w, 6, 40, s.size, v -> s.size = (int) Math.round(v));
		y += 23;
		y = styleToggle(g, "distanceScale", x, y, w, s.distanceScale, () -> s.distanceScale = !s.distanceScale);
		slider(g, tr("style.minScale"), Math.round(s.minScale * 100) + "%", x, y, w, 0.2, 1, s.minScale, v -> s.minScale = (float) v);
		y += 23;
		slider(g, tr("style.minDistance"), tr("meters", s.minDistance), x, y, w, 0, 256, s.minDistance, v -> s.minDistance = (int) Math.round(v));
		y += 23;
		slider(g, tr("style.maxDistance"), s.maxDistance == 0 ? "∞" : tr("meters", s.maxDistance), x, y, w, 0, 4000, s.maxDistance,
				v -> s.maxDistance = (int) Math.round(v / 50) * 50);
		y += 23;
		slider(g, tr("style.nearFade"), tr("meters", s.nearFade), x, y, w, 0, 64, s.nearFade, v -> s.nearFade = (int) Math.round(v));
		y += 25;
		y = styleToggle(g, "showName", x, y, w, s.showName, () -> s.showName = !s.showName);
		y = styleToggle(g, "showMeters", x, y, w, s.showMeters, () -> s.showMeters = !s.showMeters);
		y = styleToggle(g, "showAuthor", x, y, w, s.showAuthor, () -> s.showAuthor = !s.showAuthor);
		y = styleToggle(g, "showCoords", x, y, w, s.showCoords, () -> s.showCoords = !s.showCoords);
		y = styleToggle(g, "showTimer", x, y, w, s.showTimer, () -> s.showTimer = !s.showTimer);
		y = styleToggle(g, "beam", x, y, w, s.beam, () -> s.beam = !s.beam);
		y = styleToggle(g, "pulse", x, y, w, s.pulse, () -> s.pulse = !s.pulse);
		y = styleToggle(g, "dimOffCenter", x, y, w, s.dimOffCenter, () -> s.dimOffCenter = !s.dimOffCenter);
		y = styleToggle(g, "edgeIndicator", x, y, w, s.edgeIndicator, () -> s.edgeIndicator = !s.edgeIndicator);
		y = styleToggle(g, "sound", x, y, w, s.sound, () -> s.sound = !s.sound);
		slider(g, tr("style.volume"), Math.round(s.volume * 100) + "%", x, y, w, 0, 1, s.volume, v -> s.volume = (float) v);
		y += 23;
		button(g, "test", tr("style.test_sound"), x, y, w, false, () -> mod.playSound(s, 1f));
		y += 24;

		header(g, tr("style.presets"), x, y);
		y += 11;
		Map<String, MarkerStyle> presets = ModConfig.builtinPresets();
		presets.putAll(mod.config.presets);
		for (Map.Entry<String, MarkerStyle> preset : presets.entrySet()) {
			boolean custom = mod.config.presets.containsKey(preset.getKey());
			button(g, "preset" + preset.getKey(), preset.getKey(), x, y, custom ? w - 24 : w, false, () -> {
				s.copyFrom(preset.getValue());
				setField("hex", String.format("#%06X", s.color));
				mod.configChanged();
			});
			if (custom) {
				button(g, "delete" + preset.getKey(), "×", x + w - 20, y, 20, false, () -> {
					mod.config.presets.remove(preset.getKey());
					mod.configChanged();
				});
			}
			y += 20;
		}
		button(g, "reset", tr("style.reset"), x, y, w, false, () -> {
			s.copyFrom(ModConfig.defaultStyle(CATEGORIES[category]));
			setField("hex", String.format("#%06X", s.color));
			mod.configChanged();
		});
		y += 22;
		g.disableScissor();
		maxScroll = Math.max(0, y - start - listH);
		scrollTarget = Math.min(scrollTarget, maxScroll);
		trimHits(before, listTop, listTop + listH);

		int saveX = bodyX + 6 + Math.min(80, (listW - 8) / 2) + Math.min(120, (listW - 8) / 2);
		button(g, "save", tr("style.save"), saveX, bodyY + bodyH - 18, Math.max(30, bodyX + listW - saveX), false, () -> {
			String name = draft("preset");
			if (name.isEmpty()) return;
			mod.config.presets.put(name, s.copy());
			mod.configChanged();
			setField("preset", "");
		});

		preview(g, s, bodyX + bodyW - previewW, bodyY, previewW, bodyH);
	}

	private double styleToggle(GuiGraphicsExtractor g, String name, double x, double y, double w, boolean value, Runnable flip) {
		toggle(g, "style." + name + category, tr("style." + name), x, y, w, value, () -> {
			flip.run();
			mod.configChanged();
		});
		return y + 16;
	}

	private void preview(GuiGraphicsExtractor g, MarkerStyle s, int x, int y, int w, int h) {
		Draw.panel(g, x, y, w, h, 8, 0xFF0A0D12, STROKE);
		g.enableScissor(x + 1, y + 1, x + w - 1, y + h - 1);
		// A faint sky/ground split gives the colours something to contrast with.
		g.fill(x + 1, y + h * 3 / 5, x + w - 1, y + h - 1, 0xFF1C2A1E);
		g.fill(x + 1, y + 1, x + w - 1, y + h * 3 / 5, 0xFF17233A);
		double time = System.currentTimeMillis();
		double cx = x + w / 2.0, cy = y + h * 0.42;
		double distance = 32;
		double scale = Visuals.distanceScale(s, distance);
		if (s.pulse) scale *= 1 + 0.12 * Math.sin(time / 160.0);
		double size = s.size * scale * 1.4;
		if (s.beam) {
			for (int i = 0; i < 6; i++) {
				double top = cy - (i + 1) * (cy - y) / 6;
				Draw.line(g, cx, top + (cy - y) / 6, cx, top, 2, Visuals.argb(s.color, s.opacity * 0.55 * (1 - i / 6.0)));
			}
		}
		Draw.icon(g, s.shape, cx, cy, size, Visuals.argb(s.color, s.opacity));
		int ly = (int) (cy + size / 2 + 5);
		int white = Visuals.argb(0xFFFFFF, s.opacity);
		if (s.showName) {
			Draw.centered(g, tr("preview.name"), cx, ly, white);
			ly += 11;
		}
		String info = s.showMeters ? tr("meters", 32) : "";
		if (s.showTimer) info = info.isEmpty() ? tr("seconds", 7) : info + " · " + tr("seconds", 7);
		if (!info.isEmpty()) {
			Draw.centered(g, info, cx, ly, Visuals.argb(0xB6BECB, s.opacity));
			ly += 11;
		}
		if (s.showAuthor) {
			Draw.centered(g, minecraft.getUser().getName(), cx, ly, Visuals.argb(s.color, s.opacity));
			ly += 11;
		}
		if (s.showCoords) Draw.centered(g, "120 64 -48", cx, ly, Visuals.argb(0xB6BECB, s.opacity));
		g.disableScissor();
	}

	private void network(GuiGraphicsExtractor g) {
		header(g, tr("network.url"), bodyX, bodyY);
		header(g, tr("network.server"), bodyX, bodyY + 33);
		button(g, "applyUrl", tr("network.apply"), bodyX + bodyW - 84, bodyY + 12, 84, true, () -> {
			String url = draft("url");
			if (!url.startsWith("ws://") && !url.startsWith("wss://")) {
				mod.notice("error.url", "");
				return;
			}
			mod.config.relayUrl = url;
			mod.configChanged();
		});
		button(g, "applyServer", tr("network.apply"), bodyX + bodyW - 84, bodyY + 44, 84, false, () -> {
			mod.config.serverId = draft("server");
			mod.configChanged();
		});

		int half = (bodyW - 12) / 2;
		toggle(g, "auto", tr("network.auto"), bodyX, bodyY + 70, half, mod.config.autoConnect, () -> {
			mod.config.autoConnect = !mod.config.autoConnect;
			mod.configChanged();
		});
		slider(g, tr("network.ping_seconds"), tr("seconds", mod.config.pingSeconds), bodyX + half + 12, bodyY + 68, half,
				3, 60, mod.config.pingSeconds, v -> mod.config.pingSeconds = (int) Math.round(v));

		header(g, tr("network.keys"), bodyX, bodyY + 94);
		int y = bodyY + 106;
		for (KeyMapping key : new KeyMapping[] {mod.pingKey, mod.menuKey, mod.waypointKey}) {
			Draw.text(g, Component.translatable(key.getName()).getString(), bodyX, y + 5, TEXT);
			String label = binding == key ? tr("network.press_key") : key.getTranslatedKeyMessage().getString();
			button(g, "key" + key.getName(), label, bodyX + bodyW - 120, y, 120, binding == key, () -> binding = key);
			y += 21;
		}
		maxScroll = 0;
	}

	// ---- input ----

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) {
			// Later controls are drawn on top, so search backwards.
			for (int i = hits.size() - 1; i >= 0; i--) {
				Hit h = hits.get(i);
				if (!h.contains(event.x(), event.y())) continue;
				if (h.y >= bodyY && !inClip(h.y + h.h / 2, 0)) continue;
				setFocused(null);
				if (h.drag != null) {
					dragging = h;
					h.drag.accept(event.x());
				} else {
					h.click.run();
				}
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
		if (dragging != null) {
			dragging.drag.accept(event.x());
			return true;
		}
		return super.mouseDragged(event, deltaX, deltaY);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		dragging = null;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget - vertical * 24));
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (binding != null) {
			if (event.key() != GLFW.GLFW_KEY_ESCAPE) {
				binding.setKey(InputConstants.getKey(event));
				KeyMapping.resetMapping();
				minecraft.options.save();
			}
			binding = null;
			return true;
		}
		boolean typing = getFocused() instanceof EditBox;
		if (!typing && mod.menuKey.matches(event)) {
			onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void removed() {
		mod.saveConfigNow();
		super.removed();
	}
}
