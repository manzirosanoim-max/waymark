package dev.waymark.core;

public enum PingType {
	NORMAL, ENEMY, LOOT, GATHER;

	public String key() {
		return "waymark.ping." + name().toLowerCase(java.util.Locale.ROOT);
	}
}
