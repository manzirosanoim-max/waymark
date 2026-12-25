package dev.waymark.core;

import java.util.Locale;

public final class ServerIds {
	private ServerIds() { }

	/** "Play.Example.net.:25565" and "play.example.net" are the same server. */
	public static String normalize(String address) {
		String s = address.trim().toLowerCase(Locale.ROOT);
		if (s.endsWith(":25565")) s = s.substring(0, s.length() - 6);
		while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
		return s;
	}
}
