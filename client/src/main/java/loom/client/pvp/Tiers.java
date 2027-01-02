package loom.client.pvp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import loom.client.Loom;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.network.chat.Component;

/** Ranks from MCTiers next to the names. Off until the player wants it, because the site learns which players are near. */
public final class Tiers {
	private static final Option ON = Options.get("tiers"), MODE = Options.get("tiers.mode"), WHERE = Options.get("tiers.where"), OLD = Options.get("tiers.retired");
	private static final String[] MODES = { "", "vanilla", "sword", "axe", "mace", "pot", "nethop", "uhc", "smp", "spear" };
	private static final int[] COLORS = { 0xFFD479, 0xD5DEE8, 0xE0A070, 0xA8B0BA, 0x8A9098 };
	private static final long HOUR = 3_600_000_000_000L;
	private static final Map<UUID, Known> KNOWN = new ConcurrentHashMap<>();
	private static volatile long quietUntil;
	/** Made with the first question, most players never need it. */
	private static ExecutorService workers;
	private static HttpClient http;

	/** The answer for one player. `ranks` is null while it is on its way. */
	private static final class Known {
		volatile JsonObject ranks;
		final long asked = System.nanoTime();
		/** The finished text and for which settings it was made. */
		Component tag;
		int made = -1;
	}

	private Tiers() { }

	public static Component name(UUID id, Component name) {
		return ON.active() && WHERE.get() != 1 ? with(id, name) : name;
	}
	public static Component tab(UUID id, Component name) {
		return ON.active() && WHERE.get() != 0 ? with(id, name) : name;
	}
	private static Component with(UUID id, Component name) {
		// Only real accounts have random ids. Players of offline servers and server characters do not.
		if (id.version() != 4) return name;
		Known k = KNOWN.get(id);
		if (k == null || System.nanoTime() - k.asked > HOUR) {
			if (System.nanoTime() < quietUntil) return name;
			ask(id, k);
			return name;
		}
		if (k.ranks == null) return name;
		int now = (int) MODE.get() * 2 + (OLD.active() ? 1 : 0);
		if (k.made != now) {
			k.tag = tag(k.ranks, MODES[(int) MODE.get()], OLD.active());
			k.made = now;
		}
		return k.tag == null ? name : Component.empty().append(k.tag).append(" ").append(name);
	}

	/** The rank in one mode, or the best of all. */
	public static Component tag(JsonObject ranks, String mode, boolean retired) {
		int best = Integer.MAX_VALUE;
		boolean old = false;
		for (var e : ranks.entrySet()) {
			if (!mode.isEmpty() && !mode.equals(e.getKey()) || !e.getValue().isJsonObject()) continue;
			var r = e.getValue().getAsJsonObject();
			boolean gone = r.has("retired") && r.get("retired").getAsBoolean();
			int rank = r.get("tier").getAsInt() * 2 + r.get("pos").getAsInt();
			if (gone && !retired || rank >= best) continue;
			best = rank;
			old = gone;
		}
		int tier = best / 2;
		if (tier < 1 || tier > 5) return null;
		return Component.literal((old ? "R" : "") + (best % 2 == 0 ? "HT" : "LT") + tier).withColor(COLORS[tier - 1]);
	}

	/** Keeps only what is complete, so that drawing a name cannot fail on a strange answer. */
	public static JsonObject clean(JsonObject ranks) {
		var out = new JsonObject();
		for (var e : ranks.entrySet()) {
			try {
				var r = e.getValue().getAsJsonObject();
				var kept = new JsonObject();
				kept.addProperty("tier", r.get("tier").getAsInt());
				kept.addProperty("pos", r.get("pos").getAsInt());
				kept.addProperty("retired", r.has("retired") && !r.get("retired").isJsonNull() && r.get("retired").getAsBoolean());
				out.add(e.getKey(), kept);
			} catch (RuntimeException ignored) { }
		}
		return out;
	}
	private static synchronized void ask(UUID id, Known before) {
		if (KNOWN.get(id) != before) return;
		if (KNOWN.size() > 2000) KNOWN.clear();
		var known = new Known();
		KNOWN.put(id, known);
		if (workers == null) {
			// Never more than four questions at once.
			workers = Executors.newFixedThreadPool(4, Thread.ofPlatform().daemon().name("Loom tiers ", 0).factory());
			http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
		}
		workers.execute(() -> {
			try {
				if (System.nanoTime() < quietUntil) {
					KNOWN.remove(id, known);
					return;
				}
				var request = HttpRequest.newBuilder(URI.create("https://mctiers.net/api/v2/profile/" + id + "/rankings")).timeout(Duration.ofSeconds(10)).header("User-Agent", "Loom (github.com/zqqqqx/loom)").build();
				var answer = http.send(request, HttpResponse.BodyHandlers.ofString());
				switch (answer.statusCode()) {
					case 200 -> known.ranks = clean(JsonParser.parseString(answer.body()).getAsJsonObject());
					case 404 -> known.ranks = new JsonObject();
					default -> pause("answer " + answer.statusCode());
				}
			} catch (java.io.IOException | RuntimeException e) {
				pause(e.getClass().getSimpleName());
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			if (known.ranks == null) KNOWN.remove(id, known);
		});
	}
	/** The site is busy or away. It is left alone for a minute. */
	private static void pause(String why) {
		quietUntil = System.nanoTime() + 60_000_000_000L;
		Loom.LOG.info("No tiers for a minute ({})", why);
	}
}
