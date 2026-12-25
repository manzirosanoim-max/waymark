package dev.waymark.core;

/** A live marker: a ping, or a waypoint shared by another player. */
public final class Marker {
	public String id;
	public boolean waypoint;
	public PingType type = PingType.NORMAL;
	public String name = "";
	public double x;
	public double y;
	public double z;
	/** UUID of the tracked entity, or null. */
	public String entity;
	public String owner;
	public String ownerName = "";
	public long created;
	/** 0 = never expires. */
	public long expires;

	public String styleKey() {
		return waypoint ? ModConfig.WAYPOINT_STYLE : type.name();
	}
}
