package loom.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import net.minecraft.client.multiplayer.ServerData;

/** What servers forbid, by their own pages (read on 2 January 2027), and the server the player was on last. */
public final class Servers {
	/** One server's rules. `no` are ids of settings. */
	public record Rules(String name, List<String> hosts, List<String> no) { }
	public record Last(String name, String address) { }

	private static final List<Rules> RULES = new ArrayList<>();
	private static Last last;
	private static boolean read, live;

	static {
		try (var in = new InputStreamReader(Servers.class.getResourceAsStream("/servers.json"), StandardCharsets.UTF_8)) {
			for (JsonElement e : JsonParser.parseReader(in).getAsJsonArray()) {
				var o = e.getAsJsonObject();
				RULES.add(new Rules(o.get("name").getAsString(), strings(o, "hosts"), strings(o, "no")));
			}
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		for (Option o : Options.ALL.values()) {
			String names = RULES.stream().filter(r -> r.no.contains(o.id)).map(Rules::name).collect(Collectors.joining(", "));
			if (!names.isEmpty()) o.note = "Not allowed on " + names;
		}
	}

	private Servers() { }

	/** Loads the rules, so that the menu can show them. */
	static void start() { }

	private static List<String> strings(JsonObject o, String name) {
		return !o.has(name) ? List.of() : o.getAsJsonArray(name).asList().stream().map(JsonElement::getAsString).toList();
	}
	static Rules rules(String address) {
		String host = address.toLowerCase(Locale.ROOT).strip().replaceAll(":\\d+$", "").replaceAll("\\.$", "");
		return RULES.stream().filter(r -> r.hosts.stream().anyMatch(h -> host.equals(h) || host.endsWith("." + h))).findFirst().orElse(null);
	}

	/** What is switched on although this server forbids it. */
	static List<Option> against(Rules rules) {
		return rules == null ? List.of() : rules.no.stream().map(Options.ALL::get).filter(o -> o != null && o.wanted()).toList();
	}
	/** What the player has to decide before going to this server. Empty if there is nothing or it was decided before. */
	public static List<Option> asks(String address) {
		var open = against(rules(address));
		if (open.isEmpty()) return open;
		var before = strings(file(address), "decided");
		return open.stream().allMatch(o -> before.contains(o.id)) ? List.of() : open;
	}
	public static String name(String address) {
		Rules r = rules(address);
		return r == null ? address : r.name;
	}
	/** Remembers the answer for this server, for each feature. */
	public static void decide(String address, List<Option> about, boolean off) {
		var data = WorldData.read(WorldData.server(address));
		if (data == null) return;
		keep(data, "decided", about, true);
		keep(data, "allowed", about, !off);
		WorldData.write(WorldData.server(address), Loom.GSON.toJson(data));
	}
	private static void keep(JsonObject data, String list, List<Option> about, boolean in) {
		var all = new JsonArray();
		strings(data, list).stream().filter(id -> about.stream().noneMatch(o -> o.id.equals(id))).forEach(all::add);
		if (in) about.forEach(o -> all.add(o.id));
		data.add(list, all);
	}
	/** The way to the server is free. Switches off there what is forbidden and was not allowed by the player, also what is switched on later. */
	public static void joining(ServerData server, String address) {
		free();
		Rules r = rules(address);
		if (r != null) {
			var allowed = strings(file(address), "allowed");
			r.no.stream().filter(id -> !allowed.contains(id)).map(Options.ALL::get).filter(o -> o != null).forEach(o -> o.block(true));
		}
		live = true;
		last = new Last(server.name, server.ip);
		read = true;
		var kept = new JsonObject();
		kept.addProperty("name", last.name);
		kept.addProperty("address", last.address);
		WorldData.later(() -> WorldData.write(lastFile(), Loom.GSON.toJson(kept)));
	}
	/** Whether the connection that just broke was one to the last server, and not to a friend or Realms. Asked once per connection. */
	public static boolean wasLive() {
		boolean was = live;
		live = false;
		return was;
	}
	static void free() {
		Options.ALL.values().stream().filter(Option::blocked).forEach(o -> o.block(false));
	}

	public static Last last() {
		if (!read) {
			read = true;
			var o = json(lastFile());
			if (o.has("address")) last = new Last(o.has("name") ? o.get("name").getAsString() : "", o.get("address").getAsString());
		}
		return last;
	}
	private static Path lastFile() {
		return Options.folder().resolve("servers").resolve("last").resolve("server.json");
	}
	private static JsonObject file(String address) {
		return json(WorldData.server(address));
	}
	private static JsonObject json(Path file) {
		var o = WorldData.read(file);
		return o == null ? new JsonObject() : o;
	}
}
