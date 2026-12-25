package dev.waymark.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Waypoints saved as one JSON file per server, grouped by dimension. */
public final class WaypointStore {
	static final class Data {
		String server;
		Map<String, List<Waypoint>> dimensions = new LinkedHashMap<>();
	}

	private final Path dir;
	private final JsonFiles files;
	private Data data = new Data();

	public WaypointStore(Path dir, JsonFiles files) {
		this.dir = dir;
		this.files = files;
	}

	public static String fileName(String server) {
		String safe = server.replaceAll("[^A-Za-z0-9._-]", "_");
		if (safe.length() > 60) safe = safe.substring(0, 60);
		return safe + "-" + Integer.toHexString(server.hashCode()) + ".json";
	}

	public void open(String server) {
		if (server == null || server.equals(data.server)) return;
		files.flush(); // never re-read a file with a pending write
		Data loaded = JsonFiles.read(dir.resolve(fileName(server)), Data.class);
		data = loaded == null ? new Data() : loaded;
		if (data.dimensions == null) data.dimensions = new LinkedHashMap<>();
		data.dimensions.values().removeIf(java.util.Objects::isNull);
		data.dimensions.values().forEach(list -> list.removeIf(w -> w == null || w.id == null || w.name == null));
		data.server = server;
	}

	/** Live list for a dimension; call {@link #save()} after changing it. */
	public List<Waypoint> list(String dimension) {
		if (data.server == null || dimension == null) return new ArrayList<>();
		return data.dimensions.computeIfAbsent(dimension, d -> new ArrayList<>());
	}

	public void save() {
		if (data.server != null) files.write(dir.resolve(fileName(data.server)), data);
	}
}
