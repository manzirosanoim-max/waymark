package dev.waymark.core;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ModConfig {
	public static final String DEFAULT_URL = "ws://127.0.0.1:8765";
	public static final String WAYPOINT_STYLE = "WAYPOINT";

	public String relayUrl = DEFAULT_URL;
	public boolean autoConnect = true;
	/** Overrides the detected server address, so players using different addresses can sync. */
	public String serverId = "";
	public int pingSeconds = 10;
	public Map<String, MarkerStyle> styles = new LinkedHashMap<>();
	public Map<String, MarkerStyle> presets = new LinkedHashMap<>();

	public static MarkerStyle defaultStyle(String category) {
		return switch (category) {
			case "ENEMY" -> new MarkerStyle(0xFF4D5E, Shape.SKULL);
			case "LOOT" -> new MarkerStyle(0xFFC83D, Shape.CHEST);
			case "GATHER" -> new MarkerStyle(0x4DE38A, Shape.PICKAXE);
			case WAYPOINT_STYLE -> {
				MarkerStyle s = new MarkerStyle(0xB07CFF, Shape.FLAG);
				s.beam = true;
				s.showTimer = false;
				s.sound = false;
				s.nearFade = 6;
				yield s;
			}
			default -> new MarkerStyle(0x4DC3FF, Shape.DIAMOND);
		};
	}

	public static Map<String, MarkerStyle> builtinPresets() {
		Map<String, MarkerStyle> out = new LinkedHashMap<>();
		MarkerStyle minimal = new MarkerStyle(0xE8ECF2, Shape.CIRCLE);
		minimal.size = 9; minimal.opacity = 0.75f; minimal.showAuthor = false; minimal.showName = false;
		minimal.showTimer = false; minimal.sound = false;
		MarkerStyle combat = new MarkerStyle(0xFF3355, Shape.SWORD);
		combat.size = 20; combat.pulse = true; combat.beam = true; combat.volume = 1f;
		MarkerStyle scout = new MarkerStyle(0x35E0D0, Shape.STAR);
		scout.distanceScale = false; scout.beam = true; scout.showCoords = true; scout.dimOffCenter = false;
		out.put("Минимализм", minimal);
		out.put("Яркий бой", combat);
		out.put("Разведка", scout);
		return out;
	}

	public MarkerStyle style(String category) {
		return styles.computeIfAbsent(category, ModConfig::defaultStyle);
	}

	public ModConfig sanitize() {
		if (relayUrl == null || relayUrl.isBlank()) relayUrl = DEFAULT_URL;
		if (serverId == null) serverId = "";
		pingSeconds = Math.max(3, Math.min(60, pingSeconds));
		if (styles == null) styles = new LinkedHashMap<>();
		if (presets == null) presets = new LinkedHashMap<>();
		styles.values().removeIf(java.util.Objects::isNull);
		presets.values().removeIf(java.util.Objects::isNull);
		for (PingType type : PingType.values()) style(type.name());
		style(WAYPOINT_STYLE);
		styles.values().forEach(MarkerStyle::sanitize);
		presets.values().forEach(MarkerStyle::sanitize);
		return this;
	}
}
