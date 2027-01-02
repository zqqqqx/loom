package loom.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import loom.client.lyrics.Lyrics;
import net.minecraft.client.Minecraft;

/** Talks to the launcher on this PC: one line of JSON per message. Without a launcher everything else still works. */
public final class Bridge {
	private static volatile OutputStream out;

	private Bridge() { }

	static void start() {
		String[] address = System.getenv().getOrDefault("LOOM_BRIDGE", "").split(" ");
		if (address.length == 2) Thread.ofPlatform().daemon().name("Loom bridge").start(() -> run(Integer.parseInt(address[0]), address[1]));
	}

	private static void run(int port, String key) {
		try (var socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
			socket.setTcpNoDelay(true);
			out = socket.getOutputStream();
			send("key", key);
			Lyrics.forget();
			Loom.LOG.info("Connected to the launcher");
			var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
			for (String line; (line = in.readLine()) != null; ) take(JsonParser.parseString(line).getAsJsonObject());
			Loom.LOG.info("The launcher closed the connection");
		} catch (IOException | RuntimeException e) {
			// The reason only, a message can contain a session.
			Loom.LOG.info("The launcher is gone ({})", e.getClass().getSimpleName());
		}
		out = null;
		Accounts.list = java.util.List.of();
		Accounts.waiting = null;
	}

	private static void take(JsonObject m) {
		if (m.has("accounts")) {
			var list = new ArrayList<Accounts.Account>();
			for (var e : m.getAsJsonArray("accounts")) {
				var a = e.getAsJsonObject();
				list.add(new Accounts.Account(a.get("name").getAsString(), a.get("uuid").getAsString(), a.get("expired").getAsBoolean()));
			}
			Accounts.list = list;
		}
		if (m.has("session")) {
			var s = m.getAsJsonObject("session");
			Accounts.waiting = s.get("uuid").getAsString();
			Accounts.arrived(s.get("name").getAsString(), s.get("uuid").getAsString(), s.get("token").getAsString());
		}
		if (m.has("problem")) {
			Accounts.problem = m.get("problem").getAsString();
			Accounts.waiting = null;
		}
		Lyrics.take(m);
		if (m.has("settings")) Minecraft.getInstance().execute(Options::load);
	}

	public static boolean open() {
		return out != null;
	}
	public static boolean send(String what, Object value) {
		var to = out;
		if (to == null) return false;
		var m = new JsonObject();
		if (value instanceof Boolean b) m.addProperty(what, b);
		else m.addProperty(what, value.toString());
		try {
			synchronized (Bridge.class) {
				to.write((m + "\n").getBytes(StandardCharsets.UTF_8));
				to.flush();
			}
			return true;
		} catch (IOException e) {
			return false;
		}
	}
}
