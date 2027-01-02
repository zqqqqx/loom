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
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Whole looks to choose from: what is on, how it looks and where it stands. Keys, chat and the look of the menu are never touched. */
public final class Setups {
	/** Only what differs from the standard. `own` ones were made by the player. */
	public record Setup(String name, String text, Map<Option, Double> values, Map<String, float[]> places, boolean own) {
		/** Everything a setup decides, also what it puts back to the standard. */
		public Map<Option, Double> all() {
			Map<Option, Double> all = new LinkedHashMap<>();
			Options.ALL.values().stream().filter(Setups::belongs).forEach(o -> all.put(o, values.getOrDefault(o, o.usual)));
			return all;
		}
		public boolean is() {
			return all().entrySet().stream().allMatch(e -> e.getKey().has(e.getValue())) && samePlaces(places, Options.PLACES);
		}
		public void use() {
			if (now() == null) save("Before " + name);
			all().forEach((o, v) -> {
				if (!o.has(v)) o.set(v);
			});
			Options.PLACES.clear();
			places.forEach((id, p) -> Options.PLACES.put(id, p.clone()));
			Options.placed();
		}
	}

	private static final List<Setup> READY = new ArrayList<>();
	private static final int MOST = 12;
	private static List<Setup> own;

	static {
		try (var in = new InputStreamReader(Setups.class.getResourceAsStream("/setups.json"), StandardCharsets.UTF_8)) {
			for (JsonElement e : JsonParser.parseReader(in).getAsJsonArray()) READY.add(read(e.getAsJsonObject(), false));
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private Setups() { }

	/** Chat and comfort stay as they are, they are no matter of looks. */
	private static boolean belongs(Option o) {
		String module = o.module().id;
		return (!module.equals("chat") && !module.equals("tools") || o.id.equals("points")) && !o.id.startsWith("menu") && switch (o.type) {
			case TOGGLE, NUMBER, CHOICE, COLOR -> true;
			default -> false;
		};
	}
	private static boolean samePlaces(Map<String, float[]> a, Map<String, float[]> b) {
		return a.keySet().equals(b.keySet()) && a.entrySet().stream().allMatch(e -> Arrays.equals(e.getValue(), b.get(e.getKey())));
	}
	public static List<Setup> ready() {
		return READY;
	}
	public static List<Setup> own() {
		if (own == null) {
			own = new ArrayList<>();
			var file = WorldData.read(file());
			// Damaged entries are skipped, the rest still works.
			if (file != null && file.has("setups")) for (JsonElement e : file.getAsJsonArray("setups")) try {
				own.add(read(e.getAsJsonObject(), true));
			} catch (RuntimeException broken) {
				Loom.LOG.warn("A setup could not be read: {}", broken.toString());
			}
		}
		return own;
	}
	/** The one in use, or null if something was changed since. */
	public static Setup now() {
		for (Setup s : READY) if (s.is()) return s;
		for (Setup s : own()) if (s.is()) return s;
		return null;
	}
	/** Keeps what is set right now under this name. */
	public static void save(String name) {
		Map<Option, Double> values = new LinkedHashMap<>();
		Options.ALL.values().stream().filter(o -> belongs(o) && o.get() != o.usual).forEach(o -> values.put(o, o.get()));
		Map<String, float[]> places = new HashMap<>();
		Options.PLACES.forEach((id, p) -> places.put(id, p.clone()));
		own().removeIf(s -> s.name.equals(name));
		own.add(new Setup(name, "", values, places, true));
		// The oldest automatic copy goes first.
		if (own.size() > MOST) own.remove(own.stream().filter(s -> s.name.startsWith("Before ")).findFirst().orElse(own.getFirst()));
		write();
	}
	public static void remove(Setup s) {
		own().remove(s);
		write();
	}

	private static Path file() {
		return Path.of(System.getProperty("loom.setups", Options.folder().resolve("setups.json").toString()));
	}
	private static Setup read(JsonObject o, boolean own) {
		Map<Option, Double> values = new LinkedHashMap<>();
		// A newer Loom may know more settings than this one.
		o.getAsJsonObject("values").entrySet().forEach(e -> {
			Option option = Options.ALL.get(e.getKey());
			if (option != null) values.put(option, e.getValue().getAsDouble());
			else if (!own) throw new IllegalStateException("No such option: " + e.getKey());
		});
		Map<String, float[]> places = new HashMap<>();
		o.getAsJsonObject("places").entrySet().forEach(e -> places.put(e.getKey(), Loom.GSON.fromJson(e.getValue(), float[].class)));
		return new Setup(o.get("name").getAsString(), o.has("text") ? o.get("text").getAsString() : "", values, places, own);
	}
	private static void write() {
		var all = new JsonArray();
		for (Setup s : own) {
			var o = new JsonObject();
			o.addProperty("name", s.name);
			var values = new JsonObject();
			s.values.forEach((option, v) -> values.addProperty(option.id, v));
			o.add("values", values);
			o.add("places", Loom.GSON.toJsonTree(s.places));
			all.add(o);
		}
		var root = new JsonObject();
		root.add("setups", all);
		String text = Loom.GSON.toJson(root);
		WorldData.later(() -> WorldData.write(file(), text));
	}
}
