package dev.waymark.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.waymark.core.MarkerStyle;
import dev.waymark.core.PingType;
import dev.waymark.core.Visuals;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Radial selection of the ping type. Releasing the ping key confirms, the centre cancels. */
final class WheelScreen extends Screen {
	private final WaymarkClient mod;
	private final PingController pings;
	private final PingController.Target target;
	private final long opened = System.currentTimeMillis();
	private final float[] hover = new float[4];
	private PingType selected;
	private boolean done;

	// Up, right, down, left.
	private static final PingType[] ORDER = {PingType.NORMAL, PingType.ENEMY, PingType.GATHER, PingType.LOOT};
	private static final int[][] DIRECTIONS = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};

	WheelScreen(WaymarkClient mod, PingController pings, PingController.Target target) {
		super(Component.translatable("waymark.wheel"));
		this.mod = mod;
		this.pings = pings;
		this.target = target;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		// Keep the world visible: no blur.
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		double cx = width / 2.0, cy = height / 2.0;
		double dx = mouseX - cx, dy = mouseY - cy;
		selected = null;
		int sector = -1;
		if (Math.hypot(dx, dy) > 16) {
			sector = Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? 1 : 3) : (dy > 0 ? 2 : 0);
			selected = ORDER[sector];
		}
		double open = Visuals.smooth(0, 1, (System.currentTimeMillis() - opened) / 140.0);
		Draw.round(g, cx - 4, cy - 4, 8, 8, 4, Visuals.argb(0xFFFFFF, 0.5 * open));
		for (int i = 0; i < 4; i++) {
			hover[i] += ((i == sector ? 1 : 0) - hover[i]) * 0.3f;
			MarkerStyle style = mod.config.style(ORDER[i].name());
			double radius = 46 + 12 * open + 4 * hover[i];
			double x = cx + DIRECTIONS[i][0] * radius * 1.25;
			double y = cy + DIRECTIONS[i][1] * radius;
			Draw.panel(g, x - 34, y - 20, 68, 40, 9, Visuals.argb(i == sector ? 0x232A36 : 0x12151B, 0.92 * open),
					Visuals.argb(i == sector ? style.color : 0x3A4250, open));
			Draw.icon(g, style.shape, x, y - 6, 16 + 3 * hover[i], Visuals.argb(style.color, open));
			Draw.centered(g, Component.translatable(ORDER[i].key()).getString(), x, y + 7, Visuals.argb(0xE8ECF2, open));
		}
		// Fallback in case the release event was consumed elsewhere.
		InputConstants.Key bound = KeyMappingHelper.getBoundKeyOf(mod.pingKey);
		if (System.currentTimeMillis() - opened > 100 && bound.getType() == InputConstants.Type.KEYSYM
				&& !InputConstants.isKeyDown(minecraft.getWindow(), bound.getValue())) {
			confirm();
		}
	}

	private void confirm() {
		if (done) return;
		done = true;
		if (selected != null && target != null) pings.send(selected, target);
		onClose();
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		if (mod.pingKey.matches(event)) {
			confirm();
			return true;
		}
		return super.keyReleased(event);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (mod.pingKey.matchesMouse(event) || event.button() == 0) {
			confirm();
			return true;
		}
		return super.mouseReleased(event);
	}
}
