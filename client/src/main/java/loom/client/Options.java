package loom.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;

/** All settings, and the file they are kept in. */
public final class Options {
	public record Module(Option option, String text, List<Option> options) { }

	public static final List<Module> MODULES = new ArrayList<>();
	public static final Map<String, Option> ALL = new LinkedHashMap<>();
	/** Places of the parts on the screen: anchor x, anchor y, offset x, offset y. */
	public static final Map<String, float[]> PLACES = new LinkedHashMap<>();
	/** The launcher says where. One file for all packs, or one for this pack. */
	private static final Path FILE = Path.of(System.getProperty("loom.settings", FabricLoader.getInstance().getConfigDir().resolve("loom.json").toString()));
	/** What was changed here and is not in the file yet. */
	private static final Set<Option> CHANGED = new HashSet<>();
	private static boolean moved, loading;

	static {
		try (var in = new InputStreamReader(Options.class.getResourceAsStream("/options.json"), StandardCharsets.UTF_8)) {
			for (JsonElement e : JsonParser.parseReader(in).getAsJsonArray()) readModule(e.getAsJsonObject());
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		load();
		try (var in = new InputStreamReader(Options.class.getResourceAsStream("/replaced.json"), StandardCharsets.UTF_8)) {
			for (JsonElement e : JsonParser.parseReader(in).getAsJsonArray()) {
				var o = e.getAsJsonObject();
				if (!FabricLoader.getInstance().isModLoaded(o.get("mod").getAsString())) continue;
				Option same = get(o.get("option").getAsString());
				same.taken = true;
				same.note = o.get("name").getAsString() + " does this in this pack";
				same.refresh();
			}
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private Options() { }

	static Path folder() {
		return FILE.toAbsolutePath().getParent();
	}

	public static Option get(String id) {
		Option o = ALL.get(id);
		if (o == null) throw new IllegalArgumentException("No such option: " + id);
		return o;
	}

	private static void readModule(JsonObject m) {
		String name = m.get("name").getAsString();
		Option own = add(new Option(m.get("id").getAsString(), name, "Modules", "modul module ein aus", Option.Type.TOGGLE), 1, null);
		own.note = m.get("text").getAsString();
		List<Option> list = new ArrayList<>();
		for (JsonElement o : m.getAsJsonArray("options")) list.add(read(o.getAsJsonObject(), name, own));
		MODULES.add(new Module(own, m.get("text").getAsString(), list));
	}
	private static Option read(JsonObject o, String where, Option parent) {
		Option.Type type = o.has("type") ? Option.Type.valueOf(o.get("type").getAsString().toUpperCase(java.util.Locale.ROOT)) : o.has("min") ? Option.Type.NUMBER : Option.Type.TOGGLE;
		var out = new Option(o.get("id").getAsString(), o.get("name").getAsString(), where, o.has("words") ? o.get("words").getAsString() : "", type);
		if (o.has("min")) {
			out.min = o.get("min").getAsDouble();
			out.max = o.get("max").getAsDouble();
			out.step = o.get("step").getAsDouble();
		}
		if (o.has("hint")) out.hint = o.get("hint").getAsString();
		if (o.has("zero")) out.zero = o.get("zero").getAsString();
		if (o.has("note")) out.note = o.get("note").getAsString();
		if (o.has("unit")) out.unit = o.get("unit").getAsString();
		if (o.has("choices")) out.choices = o.getAsJsonArray("choices").asList().stream().map(JsonElement::getAsString).toList();
		add(out, o.has("value") ? o.get("value").getAsDouble() : o.has("on") && o.get("on").getAsBoolean() ? 1 : 0, parent);
		out.quick = o.has("quick");
		if (o.has("options")) for (JsonElement c : o.getAsJsonArray("options")) read(c.getAsJsonObject(), where + ", " + out.name, out);
		if (o.has("styles")) for (JsonElement s : o.getAsJsonArray("styles")) out.styles.add(new Option.Style(s.getAsJsonObject().get("name").getAsString(), values(s.getAsJsonObject())));
		return out;
	}
	static Map<Option, Double> values(JsonObject o) {
		Map<Option, Double> all = new LinkedHashMap<>();
		o.getAsJsonObject("values").entrySet().forEach(e -> all.put(get(e.getKey()), e.getValue().getAsDouble()));
		return all;
	}
	/** Draws something as if these values were set. */
	public static void as(Map<Option, Double> values, Runnable draw) {
		Map<Option, Double> before = new LinkedHashMap<>();
		values.forEach((o, v) -> before.put(o, o.look(v)));
		try {
			draw.run();
		} finally {
			before.forEach(Option::look);
		}
	}
	private static Option add(Option o, double value, Option parent) {
		o.parent = parent;
		o.usual = value;
		if (parent != null) parent.options.add(o);
		if (ALL.put(o.id, o) != null) throw new IllegalStateException("Twice: " + o.id);
		loading = true;
		o.set(value);
		// Rounded to its steps, so that both are really the same number.
		o.usual = o.get();
		loading = false;
		return o;
	}

	static void changed(Option o) {
		if (!loading && ALL.get(o.id) == o) CHANGED.add(o);
	}

	/** Reads the file again, for example after the launcher changed it. Unknown names are left alone. */
	public static void load() {
		if (!Files.exists(FILE)) return;
		loading = true;
		// Changes made here a moment ago win over the file.
		ALL.values().stream().filter(o -> !CHANGED.contains(o)).forEach(o -> {
			o.set(o.usual);
			o.text("");
		});
		if (!moved) PLACES.clear();
		try {
			JsonObject root = JsonParser.parseString(Files.readString(FILE)).getAsJsonObject();
			if (root.has("values")) root.getAsJsonObject("values").entrySet().forEach(e -> {
				Option o = ALL.get(e.getKey());
				if (o != null && !CHANGED.contains(o)) o.set(e.getValue().getAsDouble());
			});
			if (root.has("texts")) root.getAsJsonObject("texts").entrySet().forEach(e -> {
				Option o = ALL.get(e.getKey());
				if (o != null && !CHANGED.contains(o)) o.text(e.getValue().getAsString());
			});
			if (root.has("places") && !moved) root.getAsJsonObject("places").entrySet().forEach(e -> {
				var a = e.getValue().getAsJsonArray();
				PLACES.put(e.getKey(), new float[] { a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat(), a.get(3).getAsFloat() });
			});
		} catch (IOException | RuntimeException e) {
			// A broken file must not keep the game from starting. It is kept for a look and replaced on the next change.
			Loom.LOG.warn("Could not read {}: {}", FILE, e.toString());
			try {
				Files.copy(FILE, FILE.resolveSibling(FILE.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException ignored) { }
		} finally {
			loading = false;
		}
	}

	public static void placed() {
		moved = true;
	}

	/** Writes what changed here into the file. Everything else in it stays, another game or the launcher may have written it. */
	public static void save() {
		if (CHANGED.isEmpty() && !moved) return;
		Map<String, Double> values = new HashMap<>();
		Map<String, String> texts = new HashMap<>();
		// Only what differs from the standard is stored.
		CHANGED.forEach(o -> values.put(o.id, o.get() == o.usual ? null : o.get()));
		CHANGED.forEach(o -> texts.put(o.id, o.text().isEmpty() ? null : o.text()));
		JsonElement places = moved ? Loom.GSON.toJsonTree(PLACES) : null;
		CHANGED.clear();
		moved = false;
		WorldData.later(() -> write(values, texts, places));
	}
	private static synchronized void write(Map<String, Double> values, Map<String, String> texts, JsonElement places) {
		try {
			JsonObject root;
			try {
				root = JsonParser.parseString(Files.readString(FILE)).getAsJsonObject();
			} catch (NoSuchFileException | RuntimeException e) {
				root = new JsonObject();
			}
			JsonObject all = root.has("values") ? root.getAsJsonObject("values") : new JsonObject();
			values.forEach((id, v) -> {
				if (v == null) all.remove(id);
				else all.addProperty(id, v);
			});
			root.add("values", all);
			JsonObject written = root.has("texts") ? root.getAsJsonObject("texts") : new JsonObject();
			texts.forEach((id, t) -> {
				if (t == null) written.remove(id);
				else written.addProperty(id, t);
			});
			root.add("texts", written);
			if (places != null) root.add("places", places);
			String text = Loom.GSON.toJson(root);
			Path part = FILE.resolveSibling(FILE.getFileName() + ".part");
			Files.createDirectories(FILE.toAbsolutePath().getParent());
			Files.writeString(part, text);
			Files.move(part, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			// Other games that use the same file read it again.
			Bridge.send("saved", true);
		} catch (IOException e) {
			Loom.LOG.warn("Could not save the settings: {}", e.toString());
		}
	}
}
