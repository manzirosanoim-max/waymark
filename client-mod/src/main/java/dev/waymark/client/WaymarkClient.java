package dev.waymark.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.waymark.core.JsonFiles;
import dev.waymark.core.Marker;
import dev.waymark.core.MarkerStyle;
import dev.waymark.core.ModConfig;
import dev.waymark.core.ServerIds;
import dev.waymark.core.Session;
import dev.waymark.core.Waypoint;
import dev.waymark.core.WaypointStore;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.List;

public final class WaymarkClient implements ClientModInitializer, Session.Events {
	public static final String ID = "waymark";

	private final JsonFiles files = new JsonFiles();
	private Path configFile;
	ModConfig config;
	WaypointStore waypoints;
	Session session;
	MarkerHud hud;
	private PingController pings;

	KeyMapping pingKey;
	KeyMapping menuKey;
	KeyMapping waypointKey;

	/** Dimension of the current world, or null outside a world. */
	String dimension;
	private boolean configDirty;

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(ID, path);
	}

	@Override
	public void onInitializeClient() {
		Path configDir = FabricLoader.getInstance().getConfigDir();
		configFile = configDir.resolve(ID + ".json");
		ModConfig loaded = JsonFiles.read(configFile, ModConfig.class);
		config = (loaded == null ? new ModConfig() : loaded).sanitize();
		if (loaded == null) files.write(configFile, config);
		waypoints = new WaypointStore(configDir.resolve(ID).resolve("waypoints"), files);
		session = new Session(this, this::currentWaypoints);
		hud = new MarkerHud(this);
		pings = new PingController(this);

		KeyMapping.Category category = KeyMapping.Category.register(id("keys"));
		pingKey = key("ping", GLFW.GLFW_KEY_G, category);
		menuKey = key("menu", GLFW.GLFW_KEY_M, category);
		waypointKey = key("waypoint", GLFW.GLFW_KEY_B, category);

		ClientTickEvents.END_CLIENT_TICK.register(this::tick);
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			saveConfigNow();
			session.relay.close();
			files.flush();
		});
		LevelExtractionEvents.END_EXTRACTION.register(context -> hud.captureCamera(context.levelState().cameraRenderState));
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, id("markers"), hud::extract);
	}

	private static KeyMapping key(String name, int code, KeyMapping.Category category) {
		return KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key." + ID + "." + name, InputConstants.Type.KEYSYM, code, category));
	}

	List<Waypoint> currentWaypoints() {
		return waypoints.list(dimension);
	}

	private void tick(Minecraft client) {
		updateContext(client);
		session.relay.configure(config.relayUrl, config.autoConnect);
		session.tick(System.currentTimeMillis());
		pings.tick(client);

		while (menuKey.consumeClick()) {
			if (client.gui.screen() == null) client.gui.setScreen(new MenuScreen(this));
		}
		while (waypointKey.consumeClick()) {
			if (client.player != null && client.gui.screen() == null) {
				createWaypoint("", client.player.getX(), client.player.getY(), client.player.getZ(), false);
				notice("info.waypoint_created", "");
			}
		}
	}

	private void updateContext(Minecraft client) {
		if (client.level == null || client.player == null) {
			if (dimension != null) hud.clear();
			dimension = null;
			session.context(null, null);
			return;
		}
		session.identity(client.getUser().getProfileId().toString(), client.getUser().getName());

		String storageKey;
		String relayServer;
		if (client.getSingleplayerServer() != null) {
			String world = client.getSingleplayerServer().getWorldData().getLevelName();
			storageKey = "singleplayer:" + world;
			// Private by default: two players' local worlds are not the same place.
			relayServer = "singleplayer:" + session.self() + ":" + world;
		} else {
			storageKey = client.getCurrentServer() == null ? "unknown" : ServerIds.normalize(client.getCurrentServer().ip);
			relayServer = storageKey;
		}
		if (!config.serverId.isBlank()) relayServer = ServerIds.normalize(config.serverId);

		waypoints.open(storageKey);
		String current = client.level.dimension().identifier().toString();
		if (!current.equals(dimension)) hud.clear();
		dimension = current;
		session.context(relayServer, current);
	}

	Waypoint createWaypoint(String name, double x, double y, double z, boolean shared) {
		if (dimension == null) return null;
		List<Waypoint> list = currentWaypoints();
		String title = name.isBlank() ? Component.translatable("waymark.waypoint.default", list.size() + 1).getString() : name.trim();
		Waypoint w = new Waypoint(title, x, y, z, shared);
		list.add(w);
		waypoints.save();
		session.publish(w);
		return w;
	}

	void deleteWaypoint(Waypoint w) {
		currentWaypoints().remove(w);
		waypoints.save();
		if (w.shared) session.remove(w.id);
	}

	void toggleShared(Waypoint w) {
		w.shared = !w.shared;
		waypoints.save();
		if (w.shared) session.publish(w);
		else session.remove(w.id);
	}

	/** Marks the config for saving; written when the menu closes. */
	void configChanged() {
		configDirty = true;
	}

	void saveConfigNow() {
		if (configDirty) files.write(configFile, config.sanitize());
		configDirty = false;
	}

	void playSound(MarkerStyle style, float pitch) {
		if (!style.sound || style.volume <= 0) return;
		SoundEvent event = SoundEvent.createVariableRangeEvent(Identifier.parse("minecraft:block.note_block.bell"));
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, style.volume));
	}

	@Override
	public void notice(String key, String argument) {
		Minecraft client = Minecraft.getInstance();
		if (client.level == null) return;
		Component text = Component.literal("§b[Waymark]§r ")
				.append(Component.translatable("waymark.notice." + key, argument));
		client.gui.hud.getChat().addClientSystemMessage(text);
	}

	@Override
	public void pingArrived(Marker marker) {
		float pitch = switch (marker.type) {
			case ENEMY -> 0.7f;
			case LOOT -> 1.5f;
			case GATHER -> 1.2f;
			default -> 1f;
		};
		playSound(config.style(marker.styleKey()), pitch);
	}
}
