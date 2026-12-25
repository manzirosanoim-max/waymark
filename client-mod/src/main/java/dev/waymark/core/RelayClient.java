package dev.waymark.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Non-blocking WebSocket connection with reconnects. All public methods are called
 * from the game thread; network callbacks only fill the inbox.
 */
public final class RelayClient {
	public enum State { OFF, WAITING, CONNECTING, OPEN }

	private static final int MAX_MESSAGE = 1 << 20;
	private static final long SILENCE_LIMIT_MS = 45_000;

	private final ConcurrentLinkedQueue<JsonObject> inbox = new ConcurrentLinkedQueue<>();
	private HttpClient http;
	private String url = ModConfig.DEFAULT_URL;
	private boolean enabled;
	private volatile State state = State.OFF;
	private volatile WebSocket socket;
	private volatile int generation;
	private volatile long lastSeen;
	private CompletableFuture<?> sendChain = CompletableFuture.completedFuture(null);
	private long nextAttempt;
	private int failures;
	private String uuid;
	private String name;
	private volatile String token;

	public State state() {
		return state;
	}

	public void identity(String uuid, String name) {
		if (uuid.equals(this.uuid) && name.equals(this.name)) return;
		this.uuid = uuid;
		this.name = name;
		token = null;
		reset();
	}

	public void configure(String url, boolean enabled) {
		if (url.equals(this.url) && enabled == this.enabled) return;
		if (!url.equals(this.url)) token = null;
		this.url = url;
		this.enabled = enabled;
		reset();
	}

	private void reset() {
		close();
		failures = 0;
		nextAttempt = 0;
		state = enabled ? State.WAITING : State.OFF;
	}

	public void close() {
		generation++;
		WebSocket ws = socket;
		socket = null;
		if (ws != null) ws.abort();
		inbox.clear();
		state = State.OFF;
	}

	public void tick(long now) {
		if (!enabled || uuid == null) return;
		if (state == State.OPEN && now - lastSeen > SILENCE_LIMIT_MS) drop(generation);
		if (state == State.WAITING && now >= nextAttempt) connect(now);
	}

	private void connect(long now) {
		state = State.CONNECTING;
		int gen = ++generation;
		// Exponential backoff with a 30 s ceiling.
		nextAttempt = now + Math.min(30_000L, 1000L << Math.min(failures++, 5));
		try {
			if (http == null) http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
			http.newWebSocketBuilder()
					.connectTimeout(Duration.ofSeconds(5))
					.buildAsync(URI.create(url), new Listener(gen))
					.whenComplete((ws, error) -> {
						if (error != null) drop(gen);
					});
		} catch (RuntimeException e) { // malformed URL
			drop(gen);
		}
	}

	private synchronized void drop(int gen) {
		if (gen != generation) return;
		generation++;
		WebSocket ws = socket;
		socket = null;
		if (ws != null) ws.abort();
		state = enabled ? State.WAITING : State.OFF;
	}

	/** Returns the next received message, or null. */
	public JsonObject poll() {
		return inbox.poll();
	}

	public synchronized void send(JsonObject message) {
		WebSocket ws = socket;
		if (ws == null || state != State.OPEN) return;
		int gen = generation;
		String text = message.toString();
		sendChain = sendChain
				.handle((r, e) -> null)
				.thenCompose(ignored -> ws.sendText(text, true))
				.whenComplete((r, e) -> {
					if (e != null) drop(gen);
				});
	}

	private final class Listener implements WebSocket.Listener {
		private final int gen;
		private final StringBuilder buffer = new StringBuilder();

		Listener(int gen) {
			this.gen = gen;
		}

		@Override
		public void onOpen(WebSocket ws) {
			synchronized (RelayClient.this) {
				if (gen != generation) {
					ws.abort();
					return;
				}
				socket = ws;
				state = State.OPEN;
				lastSeen = System.currentTimeMillis();
				sendChain = CompletableFuture.completedFuture(null);
				JsonObject hello = new JsonObject();
				hello.addProperty("t", "hello");
				hello.addProperty("v", 1);
				hello.addProperty("uuid", uuid);
				hello.addProperty("name", name);
				if (token != null) hello.addProperty("token", token);
				send(hello);
			}
			ws.request(1);
		}

		@Override
		public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
			if (gen != generation) return null;
			lastSeen = System.currentTimeMillis();
			buffer.append(data);
			if (buffer.length() > MAX_MESSAGE) {
				drop(gen);
				return null;
			}
			if (last) {
				try {
					JsonObject msg = JsonParser.parseString(buffer.toString()).getAsJsonObject();
					if ("welcome".equals(msg.get("t").getAsString())) {
						token = msg.get("token").getAsString();
						failures = 0;
					}
					inbox.add(msg);
				} catch (RuntimeException e) {
					System.err.println("[waymark] Ignored malformed relay message");
				}
				buffer.setLength(0);
			}
			ws.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onPing(WebSocket ws, ByteBuffer message) {
			lastSeen = System.currentTimeMillis();
			ws.request(1);
			return null; // the JDK answers with a pong by itself
		}

		@Override
		public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
			drop(gen);
			return null;
		}

		@Override
		public void onError(WebSocket ws, Throwable error) {
			drop(gen);
		}
	}
}
