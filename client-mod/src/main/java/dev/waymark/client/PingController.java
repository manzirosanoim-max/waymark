package dev.waymark.client;

import dev.waymark.core.Marker;
import dev.waymark.core.PingType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The ping key: a tap sends a normal ping, holding opens the type wheel. */
final class PingController {
	private static final double RANGE = 256;
	private static final long HOLD_MS = 200;
	private static final long COOLDOWN_MS = 350;
	private static final int MAX_OWN = 8;

	record Target(double x, double y, double z, String entity, String name) { }

	private final WaymarkClient mod;
	private Target pending;
	private long pressedAt;
	private long lastPing;
	/** Key repeat must not reopen the wheel while the key is still held. */
	private boolean awaitingRelease;

	PingController(WaymarkClient mod) {
		this.mod = mod;
	}

	void tick(Minecraft client) {
		boolean clicked = false;
		while (mod.pingKey.consumeClick()) clicked = true;
		if (client.player == null || client.level == null || client.gui.screen() != null) {
			pending = null;
			return;
		}
		if (awaitingRelease) {
			awaitingRelease = mod.pingKey.isDown();
			return;
		}
		if (clicked && pending == null) {
			// The target is taken at press time, so the wheel does not move it.
			pending = raycast(client);
			pressedAt = System.currentTimeMillis();
		}
		if (pending == null) return;
		if (!mod.pingKey.isDown()) {
			send(PingType.NORMAL, pending);
			pending = null;
		} else if (System.currentTimeMillis() - pressedAt >= HOLD_MS) {
			client.gui.setScreen(new WheelScreen(mod, this, pending));
			pending = null;
			awaitingRelease = true;
		}
	}

	void send(PingType type, Target target) {
		long now = System.currentTimeMillis();
		if (now - lastPing < COOLDOWN_MS) return;
		lastPing = now;
		List<Marker> own = new ArrayList<>();
		for (Marker m : mod.session.markers().values()) {
			if (!m.waypoint && mod.session.self().equals(m.owner)) own.add(m);
		}
		for (int i = 0; i <= own.size() - MAX_OWN; i++) mod.session.remove(own.get(i).id);
		mod.session.ping(type, target.x, target.y, target.z, target.entity, target.name, mod.config.pingSeconds, now);
	}

	private static Target raycast(Minecraft client) {
		LocalPlayer player = client.player;
		Vec3 eye = player.getEyePosition(1f);
		Vec3 end = eye.add(player.getViewVector(1f).scale(RANGE));
		BlockHitResult block = client.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
		boolean hitBlock = block.getType() != HitResult.Type.MISS;
		double best = hitBlock ? eye.distanceTo(block.getLocation()) : RANGE;

		Entity found = null;
		for (Entity e : client.level.entitiesForRendering()) {
			if (e == player || e.isSpectator() || !(e instanceof LivingEntity || e instanceof ItemEntity)) continue;
			AABB box = e.getBoundingBox().inflate(0.3);
			Optional<Vec3> hit = box.clip(eye, end);
			if (hit.isEmpty()) continue;
			double distance = eye.distanceTo(hit.get());
			if (distance < best) {
				best = distance;
				found = e;
			}
		}
		if (found != null) {
			String name = found.getName().getString();
			return new Target(found.getX(), found.getY() + found.getBbHeight() + 0.3, found.getZ(),
					found.getUUID().toString(), name.length() > 48 ? name.substring(0, 48) : name);
		}
		if (!hitBlock) return null;
		Vec3 at = block.getLocation();
		return new Target(at.x, at.y, at.z, null, "");
	}
}
