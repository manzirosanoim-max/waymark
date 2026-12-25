package dev.waymark.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Atomic JSON reads and writes. Writes run on one background thread to keep the game smooth. */
public final class JsonFiles {
	public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "waymark-io");
		t.setDaemon(true);
		return t;
	});

	/** Returns null if the file is missing or broken; a broken file is kept as *.bad. */
	public static <T> T read(Path file, Class<T> type) {
		if (!Files.isRegularFile(file)) return null;
		try {
			return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), type);
		} catch (IOException | RuntimeException e) {
			try {
				Files.copy(file, file.resolveSibling(file.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException ignored) {
				// The original stays in place.
			}
			return null;
		}
	}

	/** Serializes on the caller thread (consistent snapshot), writes in the background. */
	public void write(Path file, Object value) {
		String json = GSON.toJson(value);
		io.execute(() -> {
			try {
				Files.createDirectories(file.toAbsolutePath().getParent());
				Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
				Files.writeString(tmp, json, StandardCharsets.UTF_8);
				try {
					Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				} catch (AtomicMoveNotSupportedException e) {
					Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
				}
			} catch (IOException e) {
				System.err.println("[waymark] Could not save " + file + ": " + e);
			}
		});
	}

	/** Waits for queued writes. */
	public void flush() {
		try {
			io.submit(() -> { }).get(5, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			System.err.println("[waymark] Flush failed: " + e);
		}
	}
}
