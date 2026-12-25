package dev.waymark.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** Party and marker state. Single-threaded: everything runs on the game thread. */
public final class Session {
	public record Member(String uuid, String name, boolean online, boolean sameContext) { }
	public record Party(String code, String leader, List<Member> members) { }
	public record Invite(String code, String from, long expires) { }

	public interface Events {
		/** key is a translation key suffix: "error.bad_code", "info.kicked", ... */
		void notice(String key, String argument);
		void pingArrived(Marker marker);
	}

	public final RelayClient relay = new RelayClient();
	private final Map<String, Marker> markers = new LinkedHashMap<>();
	private final Events events;
	private final Supplier<List<Waypoint>> localWaypoints;
	private Party party;
	private Invite invite;
	private String self = "";
	private String selfName = "";
	private String server;
	private String dimension;
	private boolean welcomed;

	public Session(Events events, Supplier<List<Waypoint>> localWaypoints) {
		this.events = events;
		this.localWaypoints = localWaypoints;
	}

	public Party party() { return party; }
	public Invite invite() { return invite; }
	public Map<String, Marker> markers() { return markers; }
	public String self() { return self; }
	public boolean online() { return welcomed && relay.state() == RelayClient.State.OPEN; }
	public boolean isLeader() { return party != null && party.leader().equals(self); }

	public void identity(String uuid, String name) {
		if (uuid.equals(self) && name.equals(selfName)) return;
		self = uuid;
		selfName = name;
		relay.identity(uuid, name);
		offline();
	}

	/** Pass nulls when not in a world. */
	public void context(String server, String dimension) {
		if (java.util.Objects.equals(server, this.server) && java.util.Objects.equals(dimension, this.dimension)) return;
		this.server = server;
		this.dimension = dimension;
		markers.clear();
		sendContext();
	}

	public void tick(long now) {
		relay.tick(now);
		JsonObject msg;
		while ((msg = relay.poll()) != null) {
			try {
				handle(msg, now);
			} catch (RuntimeException e) {
				System.err.println("[waymark] Bad relay message: " + e);
			}
		}
		if (welcomed && relay.state() != RelayClient.State.OPEN) offline();
		if (invite != null && now >= invite.expires()) invite = null;
		markers.values().removeIf(m -> m.expires != 0 && now >= m.expires);
	}

	private void offline() {
		welcomed = false;
		party = null;
		invite = null;
		// Own pings are local knowledge; everything from other players is gone.
		markers.values().removeIf(m -> !self.equals(m.owner));
	}

	private void handle(JsonObject msg, long now) {
		switch (msg.get("t").getAsString()) {
			case "welcome" -> {
				welcomed = true;
				sendContext();
			}
			case "party.state" -> {
				JsonElement raw = msg.get("party");
				if (raw == null || raw.isJsonNull()) {
					party = null;
					return;
				}
				JsonObject p = raw.getAsJsonObject();
				List<Member> members = new ArrayList<>();
				for (JsonElement el : p.getAsJsonArray("members")) {
					JsonObject m = el.getAsJsonObject();
					members.add(new Member(m.get("uuid").getAsString(), m.get("name").getAsString(),
							m.get("online").getAsBoolean(), m.get("sameContext").getAsBoolean()));
				}
				party = new Party(p.get("code").getAsString(), p.get("leader").getAsString(), List.copyOf(members));
				invite = null;
			}
			case "party.invited" -> {
				invite = new Invite(msg.get("code").getAsString(), msg.get("from").getAsString(),
						now + msg.get("expiresIn").getAsLong());
				events.notice("info.invited", invite.from());
			}
			case "marker.add" -> {
				Marker m = parse(msg.getAsJsonObject("marker"), now);
				Marker old = markers.put(m.id, m);
				if (old == null && !m.waypoint) events.pingArrived(m);
			}
			case "marker.remove" -> markers.remove(msg.get("id").getAsString());
			case "marker.sync" -> sync(msg.getAsJsonArray("markers"), now);
			case "error" -> events.notice("error." + msg.get("code").getAsString(), "");
			case "info" -> events.notice("info." + msg.get("code").getAsString(), msg.get("message").getAsString());
			default -> { }
		}
	}

	private void sync(JsonArray array, long now) {
		markers.clear();
		if (server == null) return;
		Map<String, Waypoint> mine = new HashMap<>();
		if (party != null) {
			for (Waypoint w : localWaypoints.get()) if (w.shared) mine.put(w.id, w);
		}
		for (JsonElement el : array) {
			Marker m = parse(el.getAsJsonObject(), now);
			if (m.waypoint && self.equals(m.owner)) {
				Waypoint local = mine.get(m.id);
				if (local == null) remove(m.id); // deleted or made private while offline
				else if (local.name.equals(m.name) && local.x == m.x && local.y == m.y && local.z == m.z) mine.remove(m.id);
			} else {
				markers.put(m.id, m);
			}
		}
		mine.values().forEach(this::publish);
	}

	private static Marker parse(JsonObject o, long now) {
		Marker m = new Marker();
		m.id = o.get("id").getAsString();
		m.waypoint = "waypoint".equals(o.get("kind").getAsString());
		if (o.has("type")) m.type = PingType.valueOf(o.get("type").getAsString());
		m.name = o.get("name").getAsString();
		m.x = o.get("x").getAsDouble();
		m.y = o.get("y").getAsDouble();
		m.z = o.get("z").getAsDouble();
		if (o.has("entity")) m.entity = o.get("entity").getAsString();
		m.owner = o.get("owner").getAsString();
		m.ownerName = o.get("ownerName").getAsString();
		m.created = now;
		if (o.has("remaining")) m.expires = now + o.get("remaining").getAsLong();
		return m;
	}

	private void sendContext() {
		if (!welcomed) return;
		JsonObject msg = message("context");
		boolean inWorld = server != null && dimension != null;
		msg.add("server", inWorld ? new com.google.gson.JsonPrimitive(server) : JsonNull.INSTANCE);
		msg.add("dimension", inWorld ? new com.google.gson.JsonPrimitive(dimension) : JsonNull.INSTANCE);
		relay.send(msg);
	}

	private static JsonObject message(String type) {
		JsonObject o = new JsonObject();
		o.addProperty("t", type);
		return o;
	}

	private void send(String type, String key, String value) {
		JsonObject msg = message(type);
		if (key != null) msg.addProperty(key, value);
		relay.send(msg);
	}

	public void createParty() { send("party.create", null, null); }
	public void join(String code) { send("party.join", "code", code.trim()); }
	public void leave() { send("party.leave", null, null); }
	public void invite(String target) { send("party.invite", "target", target.trim()); }
	public void kick(String uuid) { send("party.kick", "uuid", uuid); }

	public Marker ping(PingType type, double x, double y, double z, String entity, String name, int seconds, long now) {
		Marker m = new Marker();
		m.id = UUID.randomUUID().toString();
		m.type = type;
		m.name = name;
		m.x = x;
		m.y = y;
		m.z = z;
		m.entity = entity;
		m.owner = self;
		m.ownerName = selfName;
		m.created = now;
		m.expires = now + seconds * 1000L;
		markers.put(m.id, m);
		if (party != null) {
			JsonObject data = data(m.id, "ping", name, x, y, z);
			data.addProperty("type", type.name());
			data.addProperty("ttl", seconds);
			if (entity != null) data.addProperty("entity", entity);
			JsonObject msg = message("marker.add");
			msg.add("marker", data);
			relay.send(msg);
		}
		events.pingArrived(m);
		return m;
	}

	/** Sends a shared waypoint to the party (no-op outside a party). */
	public void publish(Waypoint w) {
		if (party == null || !w.shared) return;
		JsonObject msg = message("marker.add");
		msg.add("marker", data(w.id, "waypoint", w.name, w.x, w.y, w.z));
		relay.send(msg);
	}

	public void remove(String id) {
		markers.remove(id);
		if (party != null) send("marker.remove", "id", id);
	}

	private static JsonObject data(String id, String kind, String name, double x, double y, double z) {
		JsonObject o = new JsonObject();
		o.addProperty("id", id);
		o.addProperty("kind", kind);
		o.addProperty("name", name);
		o.addProperty("x", x);
		o.addProperty("y", y);
		o.addProperty("z", z);
		return o;
	}
}
