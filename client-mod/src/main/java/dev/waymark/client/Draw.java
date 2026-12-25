package dev.waymark.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.waymark.core.Shape;
import dev.waymark.core.ShapeRaster;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * 2D primitives. Icons and round corners are white textures generated once per physical
 * pixel size and drawn 1:1, so they stay sharp at any GUI scale and cost one quad each.
 */
final class Draw {
	private static final Map<String, Identifier> TEXTURES = new HashMap<>();

	private Draw() { }

	private static float scale(GuiGraphicsExtractor g) {
		return Minecraft.getInstance().getWindow().getWidth() / (float) Math.max(1, g.guiWidth());
	}

	private static Identifier texture(String name, NativeImage image) {
		Identifier id = WaymarkClient.id("generated/" + name);
		Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(id::toString, image));
		TEXTURES.put(name, id);
		return id;
	}

	private static Identifier shapeTexture(Shape shape, int n) {
		String name = shape.name().toLowerCase(java.util.Locale.ROOT) + "_" + n;
		Identifier id = TEXTURES.get(name);
		if (id != null) return id;
		NativeImage image = new NativeImage(n, n, true);
		for (ShapeRaster.Rect r : ShapeRaster.get(shape, n)) {
			int color = (r.alpha() * 255 / 16) << 24 | 0xFFFFFF;
			for (int y = r.y(); y < r.y() + r.height(); y++) {
				for (int x = r.x(); x < r.x() + r.width(); x++) image.setPixel(x, y, color);
			}
		}
		return texture(name, image);
	}

	/** Icon centred at (cx, cy) with the given size in GUI pixels, plus a soft drop shadow. */
	static void icon(GuiGraphicsExtractor g, Shape shape, double cx, double cy, double size, int argb) {
		if (argb >>> 24 < 4) return;
		float s = scale(g);
		int n = Math.max(4, Math.min(192, (int) Math.round(size * s / 2) * 2));
		Identifier id = shapeTexture(shape, n);
		int x = (int) Math.round(cx * s - n / 2.0);
		int y = (int) Math.round(cy * s - n / 2.0);
		int shadow = Math.max(1, n / 16);
		g.pose().pushMatrix();
		g.pose().scale(1f / s);
		g.blit(RenderPipelines.GUI_TEXTURED, id, x + shadow, y + shadow, 0f, 0f, n, n, n, n, (argb >>> 24) * 3 / 4 << 24);
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0f, 0f, n, n, n, n, argb);
		g.pose().popMatrix();
	}

	private static Identifier disc(int radius) {
		String name = "disc_" + radius;
		Identifier id = TEXTURES.get(name);
		if (id != null) return id;
		int n = radius * 2;
		NativeImage image = new NativeImage(n, n, true);
		for (int y = 0; y < n; y++) {
			for (int x = 0; x < n; x++) {
				double d = Math.hypot(x + .5 - radius, y + .5 - radius);
				int alpha = (int) Math.round(Math.max(0, Math.min(1, radius - d + .5)) * 255);
				image.setPixel(x, y, alpha << 24 | 0xFFFFFF);
			}
		}
		return texture(name, image);
	}

	/** Rounded rectangle, in physical pixels. */
	private static void roundRaw(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int argb) {
		r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
		if (w <= 0 || h <= 0) return;
		if (r == 0) {
			g.fill(x, y, x + w, y + h, argb);
			return;
		}
		g.fill(x + r, y, x + w - r, y + h, argb);
		g.fill(x, y + r, x + r, y + h - r, argb);
		g.fill(x + w - r, y + r, x + w, y + h - r, argb);
		Identifier id = disc(r);
		int n = r * 2;
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0f, 0f, r, r, n, n, argb);
		g.blit(RenderPipelines.GUI_TEXTURED, id, x + w - r, y, (float) r, 0f, r, r, n, n, argb);
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y + h - r, 0f, (float) r, r, r, n, n, argb);
		g.blit(RenderPipelines.GUI_TEXTURED, id, x + w - r, y + h - r, (float) r, (float) r, r, r, n, n, argb);
	}

	static void round(GuiGraphicsExtractor g, double x, double y, double w, double h, double radius, int argb) {
		panel(g, x, y, w, h, radius, argb, 0);
	}

	/** Rounded rectangle with a one-physical-pixel outline (stroke 0 = none). */
	static void panel(GuiGraphicsExtractor g, double x, double y, double w, double h, double radius, int fill, int stroke) {
		float s = scale(g);
		int px = (int) Math.round(x * s), py = (int) Math.round(y * s);
		int pw = (int) Math.round(w * s), ph = (int) Math.round(h * s);
		int r = (int) Math.round(radius * s);
		g.pose().pushMatrix();
		g.pose().scale(1f / s);
		if (stroke >>> 24 != 0) {
			roundRaw(g, px, py, pw, ph, r, stroke);
			roundRaw(g, px + 1, py + 1, pw - 2, ph - 2, r - 1, fill);
		} else {
			roundRaw(g, px, py, pw, ph, r, fill);
		}
		g.pose().popMatrix();
	}

	static void line(GuiGraphicsExtractor g, double x1, double y1, double x2, double y2, double width, int argb) {
		if (argb >>> 24 == 0) return;
		float s = scale(g);
		double dx = (x2 - x1) * s, dy = (y2 - y1) * s;
		int length = (int) Math.ceil(Math.hypot(dx, dy));
		int w = Math.max(1, (int) Math.round(width * s));
		g.pose().pushMatrix();
		g.pose().scale(1f / s);
		g.pose().translate((float) (x1 * s), (float) (y1 * s));
		g.pose().rotate((float) Math.atan2(dy, dx));
		g.fill(0, -w / 2, length, -w / 2 + w, argb);
		g.pose().popMatrix();
	}

	static void text(GuiGraphicsExtractor g, String text, double x, double y, int argb) {
		// Very low alpha is treated as opaque by the text renderer.
		if (argb >>> 24 < 8 || text.isEmpty()) return;
		g.text(Minecraft.getInstance().font, text, (int) Math.round(x), (int) Math.round(y), argb);
	}

	static void centered(GuiGraphicsExtractor g, String text, double cx, double y, int argb) {
		text(g, text, cx - width(text) / 2.0, y, argb);
	}

	static int width(String text) {
		return Minecraft.getInstance().font.width(text);
	}

	/** Cuts the text with an ellipsis to fit. */
	static String fit(String text, int maxWidth) {
		Font font = Minecraft.getInstance().font;
		if (font.width(text) <= maxWidth) return text;
		return font.plainSubstrByWidth(text, Math.max(0, maxWidth - font.width("…"))) + "…";
	}
}
