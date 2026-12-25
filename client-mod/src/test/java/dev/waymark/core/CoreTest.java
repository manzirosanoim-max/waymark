package dev.waymark.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Dependency-free tests of the game-independent code. With the environment variable
 * WAYMARK_RELAY=ws://... two real sessions are also run against a relay server.
 */
public final class CoreTest {
	private static int checks;

	private static void check(boolean ok, String what) {
		checks++;
		if (!ok) throw new AssertionError(what);
	}

	public static void main(String[] args) throws Exception {
		config();
		storage();
		projector();
		raster();
		String url = System.getenv("WAYMARK_RELAY");
		if (url != null) network(url);
		System.out.println("CoreTest passed: " + checks + " checks" + (url == null ? " (network skipped)" : ""));
	}

	private static void config() throws Exception {
		Path dir = Files.createTempDirectory("waymark");
		JsonFiles files = new JsonFiles();
		ModConfig c = new ModConfig().sanitize();
		check(c.styles.size() == 5, "five styles");
		c.style("ENEMY").color = 0x123456;
		files.write(dir.resolve("c.json"), c);
		files.flush();
		ModConfig back = JsonFiles.read(dir.resolve("c.json"), ModConfig.class).sanitize();
		check(back.style("ENEMY").color == 0x123456, "color survives");
		Files.writeString(dir.resolve("c.json"), "{\"pingSeconds\": 999, \"styles\": {\"LOOT\": {\"shape\": \"NOPE\", \"size\": -5}, \"X\": null}}");
		ModConfig odd = JsonFiles.read(dir.resolve("c.json"), ModConfig.class).sanitize();
		check(odd.pingSeconds == 60 && odd.style("LOOT").shape == Shape.DIAMOND && odd.style("LOOT").size == 6, "sanitized");
		check(odd.style("LOOT").showName, "missing fields keep defaults");
		Files.writeString(dir.resolve("c.json"), "{broken");
		check(JsonFiles.read(dir.resolve("c.json"), ModConfig.class) == null, "broken file");
		check(Files.exists(dir.resolve("c.json.bad")), "broken file kept");
		check(MarkerStyle.parseHex("#ff00Aa") == 0xFF00AA && MarkerStyle.parseHex("zz") == -1, "hex");
		check(ServerIds.normalize(" Play.Example.NET.:25565").equals("play.example.net"), "server id");
	}

	private static void storage() throws Exception {
		Path dir = Files.createTempDirectory("waymark");
		JsonFiles files = new JsonFiles();
		WaypointStore store = new WaypointStore(dir, files);
		store.open("a.example");
		store.list("minecraft:overworld").add(new Waypoint("Дом", 1, 2, 3, false));
		store.save();
		store.open("b.example");
		check(store.list("minecraft:overworld").isEmpty(), "separated by server");
		store.open("a.example");
		check(store.list("minecraft:overworld").getFirst().name.equals("Дом"), "reloaded");
		check(store.list("minecraft:the_nether").isEmpty(), "separated by dimension");
	}

	private static void projector() {
		Projector p = new Projector();
		// 90 degree vertical FOV, aspect 2, looking down -z.
		p.matrix[0] = 0.5f;
		p.matrix[5] = 1f;
		p.matrix[10] = -1f;
		p.matrix[11] = -1f;
		p.matrix[14] = -0.1f;
		Projector.Point out = new Projector.Point();
		p.project(0, 0, -10, 400, 200, 10, out);
		check(out.onScreen && Math.abs(out.x - 200) < 1e-6 && Math.abs(out.y - 100) < 1e-6, "center");
		p.project(5, 5, -10, 400, 200, 10, out);
		check(out.onScreen && out.x > 200 && out.y < 100, "up right");
		p.project(100, 0, -10, 400, 200, 10, out);
		check(!out.onScreen && Math.abs(out.x - 390) < 1e-6, "right edge");
		p.project(-3, 0, 10, 400, 200, 10, out);
		check(!out.onScreen && Math.abs(out.x - 10) < 1e-6, "behind left");
		p.project(0, 0, 10, 400, 200, 10, out);
		check(!out.onScreen && Math.abs(out.y - 190) < 1e-6, "directly behind");
		double[] s = new double[4];
		check(p.segment(0, -100, -10, 0, 100, -10, 400, 200, s) && s[1] == 200 && s[3] == 0, "clipped beam");
		check(!p.segment(0, 0, 5, 0, 10, 5, 400, 200, s), "beam behind");
		MarkerStyle style = new MarkerStyle();
		style.maxDistance = 100;
		check(Visuals.distanceAlpha(style, 50) == 1 && Visuals.distanceAlpha(style, 101) == 0, "range");
		check(Visuals.distanceAlpha(style, 1) == 0, "hidden when near");
	}

	private static void raster() {
		for (Shape shape : Shape.values()) {
			for (int size : new int[] {8, 28, 64, 120}) {
				boolean[] used = new boolean[size * size];
				List<ShapeRaster.Rect> rects = ShapeRaster.get(shape, size);
				check(!rects.isEmpty(), "empty " + shape);
				for (ShapeRaster.Rect r : rects) {
					for (int y = r.y(); y < r.y() + r.height(); y++) {
						for (int x = r.x(); x < r.x() + r.width(); x++) {
							check(x >= 0 && y >= 0 && x < size && y < size && !used[y * size + x], "overlap " + shape);
							used[y * size + x] = true;
						}
					}
				}
			}
			System.out.println(shape + " @32px: " + ShapeRaster.get(shape, 32).size() + " rects");
		}
	}

	private static final class Peer implements Session.Events {
		final List<Waypoint> waypoints = new ArrayList<>();
		final List<String> notices = new ArrayList<>();
		final Session session = new Session(this, () -> waypoints);

		Peer(String url, String name) {
			session.identity(UUID.randomUUID().toString(), name);
			session.relay.configure(url, true);
			session.context("test.server", "minecraft:overworld");
		}

		@Override public void notice(String key, String argument) { notices.add(key); }
		@Override public void pingArrived(Marker marker) { }
	}

	private static void await(List<Peer> peers, BooleanSupplier done, String what) throws InterruptedException {
		long end = System.currentTimeMillis() + 5000;
		while (System.currentTimeMillis() < end) {
			peers.forEach(p -> p.session.tick(System.currentTimeMillis()));
			if (done.getAsBoolean()) {
				checks++;
				return;
			}
			Thread.sleep(10);
		}
		throw new AssertionError("timeout: " + what);
	}

	private static void network(String url) throws Exception {
		Peer a = new Peer(url, "Alice");
		Peer b = new Peer(url, "Bob");
		List<Peer> peers = List.of(a, b);
		await(peers, () -> a.session.online() && b.session.online(), "connect");
		Waypoint base = new Waypoint("База", 10, 64, 20, true);
		a.waypoints.add(base);
		a.session.createParty();
		await(peers, () -> a.session.party() != null, "create");
		a.session.invite("Bob");
		await(peers, () -> b.session.invite() != null, "invite");
		b.session.join(b.session.invite().code());
		await(peers, () -> b.session.party() != null && b.session.markers().containsKey(base.id), "join + waypoint sync");

		Marker ping = a.session.ping(PingType.LOOT, 1, 2, 3, null, "Сундук", 30, System.currentTimeMillis());
		await(peers, () -> b.session.markers().containsKey(ping.id), "ping");
		check(b.session.markers().get(ping.id).name.equals("Сундук"), "utf-8");

		b.session.context("test.server", "minecraft:the_nether");
		check(b.session.markers().isEmpty(), "cleared on dimension change");
		b.session.context("test.server", "minecraft:overworld");
		await(peers, () -> b.session.markers().size() == 2, "resync");

		// Deleted while away: the owner's next sync removes it for everyone.
		a.session.context(null, null);
		a.waypoints.clear();
		a.session.context("test.server", "minecraft:overworld");
		await(peers, () -> !b.session.markers().containsKey(base.id), "stale waypoint removed");

		b.session.relay.configure(url, false);
		b.session.tick(System.currentTimeMillis());
		b.session.relay.configure(url, true);
		await(peers, () -> b.session.party() != null && b.session.markers().containsKey(ping.id), "reconnect resumes");

		a.session.kick(b.session.self());
		await(peers, () -> b.session.party() == null && b.notices.contains("info.kicked"), "kick");
		check(b.session.markers().values().stream().allMatch(m -> m.owner.equals(b.session.self())), "no leftovers");
		a.session.relay.close();
		b.session.relay.close();
	}
}
