package loom.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import loom.client.items.Contents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelResource;

/** What belongs to one world or server: locked slots and waypoints. It lies in the world's own folder, or next to the settings for servers. */
public final class WorldData {
	private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("Loom files").factory());
	static {
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			WRITER.shutdown();
			try {
				WRITER.awaitTermination(5, TimeUnit.SECONDS);
			} catch (InterruptedException ignored) { }
		}));
	}
	private static Object connection;
	private static Path file;
	private static JsonObject data = new JsonObject();
	/** When the player came in, to tell a dropped connection from one that never worked. */
	private static long since;
	/** Goes up with every other world, so that others can keep what they made of the data. */
	public static int version;

	private WorldData() { }

	/** The data of where the player is now. Read once per visit. */
	public static JsonObject now() {
		var mc = Minecraft.getInstance();
		Object current = mc.getConnection();
		if (current == connection) return data;
		connection = current;
		version++;
		Contents.openedEnder(List.of());
		data = new JsonObject();
		file = null;
		if (current == null) return data;
		since = System.nanoTime();
		loom.client.play.Again.in();
		var own = mc.getSingleplayerServer();
		var server = mc.getCurrentServer();
		if (own != null) Servers.free();
		if (own != null) file = own.getWorldPath(LevelResource.ROOT).resolve("loom.json").normalize();
		else if (server != null) file = server(server.ip);
		if (file == null) return data;
		JsonObject there = read(file);
		// What cannot be read right now must not be overwritten.
		if (there == null) file = null;
		else data = there;
		return data;
	}
	/** An empty object if there is nothing yet, or null if the file is there but cannot be reached. A damaged one is put aside. */
	static JsonObject read(Path file) {
		try {
			return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
		} catch (NoSuchFileException e) {
			return new JsonObject();
		} catch (IOException e) {
			Loom.LOG.warn("Could not read {}: {}", file.getFileName(), e.toString());
			return null;
		} catch (RuntimeException e) {
			Loom.LOG.warn("{} is damaged: {}", file.getFileName(), e.toString());
			try {
				Files.copy(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
				return new JsonObject();
			} catch (IOException kept) {
				return null;
			}
		}
	}
	public static Path server(String address) {
		String name = address.toLowerCase(Locale.ROOT).strip().replaceAll("\\.?(:25565)?$", "").replaceAll("[^a-z0-9._-]", "_");
		return Options.folder().resolve("servers").resolve(name.isEmpty() ? "_" : name + ".json");
	}
	/** Seconds since the player came in. */
	public static long seconds() {
		return (System.nanoTime() - since) / 1_000_000_000L;
	}

	public static void save() {
		if (file == null) return;
		Path to = file;
		String text = Loom.GSON.toJson(data);
		later(() -> write(to, text));
	}
	/** Writes in the order of the calls. What is still waiting when the game closes is finished first. */
	public static void later(Runnable what) {
		WRITER.execute(what);
	}
	public static synchronized void write(Path file, String text) {
		try {
			Files.createDirectories(file.getParent());
			Path part = file.resolveSibling(file.getFileName() + ".part");
			Files.writeString(part, text);
			Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			Loom.LOG.warn("Could not save {}: {}", file.getFileName(), e.toString());
		}
	}
}
