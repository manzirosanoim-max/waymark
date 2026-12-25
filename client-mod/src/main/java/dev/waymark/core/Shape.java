package dev.waymark.core;

public enum Shape {
	DIAMOND, CIRCLE, SHIELD, SKULL, STAR, FLAG, CHEST, SWORD, PICKAXE, HOUSE, PORTAL;

	public String key() {
		return "waymark.shape." + name().toLowerCase(java.util.Locale.ROOT);
	}
}
