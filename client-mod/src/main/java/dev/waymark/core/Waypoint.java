package dev.waymark.core;

import java.util.UUID;

public final class Waypoint {
	public String id = UUID.randomUUID().toString();
	public String name = "";
	public double x;
	public double y;
	public double z;
	/** true = "Вся пати", false = "Только я". */
	public boolean shared;
	public boolean visible = true;
	public long created = System.currentTimeMillis();

	public Waypoint() { }

	public Waypoint(String name, double x, double y, double z, boolean shared) {
		this.name = name;
		this.x = x;
		this.y = y;
		this.z = z;
		this.shared = shared;
	}
}
