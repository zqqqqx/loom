package loom.test;

import static loom.test.Steps.check;

import com.google.gson.JsonParser;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import loom.client.Options;
import loom.client.lyrics.Lyrics;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** A made-up song, told the way the launcher does it. */
final class LyricsTest {
	private final Steps s;
	private final TestSingleplayerContext world;

	LyricsTest(Steps s, TestSingleplayerContext world) {
		this.s = s;
		this.world = world;
	}
	private void say(String json) {
		var m = JsonParser.parseString(json).getAsJsonObject();
		s.run(mc -> Lyrics.take(m));
		s.test.waitTick();
	}
	private void song(int at, boolean lyrics) {
		say("{\"song\":{\"title\":\"Paper Lanterns\",\"artist\":\"The Test Band\",\"length\":60000,\"at\":" + at + ",\"playing\":true,\"colors\":[16738922,8370431],\"cover\":\"" + cover() + "\"}}");
		if (lyrics) say("{\"lyrics\":[[2000,\"Paper lanterns over the quiet sea\",[]],[5200,\"carry every little thing we said to somewhere far and bright\",[]],[9500,\"\",[]],[20000,\"Slowly now\",[20000,20900]]]}");
	}
	private static String cover() {
		var image = new java.awt.image.BufferedImage(96, 96, java.awt.image.BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < 96; y++) for (int x = 0; x < 96; x++) image.setRGB(x, y, Color.HSBtoRGB((x + y) / 400f, 0.7f, Math.hypot(x - 48, y - 40) < 22 ? 1 : 0.5f));
		var out = new ByteArrayOutputStream();
		try {
			javax.imageio.ImageIO.write(image, "png", out);
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
		return Base64.getEncoder().encodeToString(out.toByteArray());
	}
	private void style(int n, int where) {
		s.run(mc -> {
			var lyrics = Options.get("lyrics");
			lyrics.set(1);
			lyrics.styles.get(n).use();
			Options.get("lyrics.where").set(where);
		});
	}
	void run() {
		world.getServer().runCommand("time set 13200");
		world.getServer().runCommand("weather clear");
		world.getServer().runCommand("execute as @a at @s run tp @s ~ ~ ~ 0 -14");
		s.test.waitTicks(10);
		// Every look at the same three moments: a line begins, it is sung, the next one takes its place.
		String[] names = { "clean", "cover", "dreamy", "comic", "script" };
		for (int n = 0; n < 5; n++) {
			style(n, n == 3 ? 2 : n == 4 ? 1 : 0);
			song(1900, true);
			for (int at : new int[] { 2350, 3400, 5500, 8000 }) {
				say("{\"at\":" + at + ",\"playing\":true}");
				s.test.waitTicks(at == 2350 && n == 0 ? 12 : 3);
				s.real("lyrics-" + names[n] + "-" + at);
			}
		}
		world.getServer().runCommand("time set noon");
		style(0, 0);
		say("{\"at\":3400,\"playing\":true}");
		s.test.waitTicks(3);
		s.real("lyrics-day");
		world.getServer().runCommand("time set 13200");
		style(1, 0);
		song(0, true);
		s.test.waitTicks(14);
		s.real("lyrics-card");
		style(0, 2);
		song(0, false);
		s.test.waitTicks(14);
		s.real("lyrics-card-flat");
		// Right in front of a wall the words have to stay in front of it.
		world.getServer().runCommand("execute at @a run fill ~-6 ~ ~2 ~6 ~5 ~2 minecraft:stone");
		style(4, 1);
		song(3300, true);
		s.test.waitTicks(12);
		style(4, 2);
		s.test.waitTicks(2);
		check(s.ask(mc -> Lyrics.place()) == 2, "another place counts at once");
		style(4, 1);
		s.test.waitTicks(12);
		s.real("lyrics-wall");
		world.getServer().runCommand("execute at @a run fill ~-6 ~ ~2 ~6 ~5 ~2 minecraft:air");
		// Everything else one can set, all at once.
		style(4, 2);
		s.run(mc -> {
			Options.get("lyrics.side").set(-50);
			Options.get("lyrics.height").set(80);
			Options.get("lyrics.gap").set(3);
			Options.get("lyrics.row").set(100);
			Options.get("lyrics.dark").set(0xFF6A1030L);
			Options.get("lyrics.opacity").set(80);
			Options.get("lyrics.follow").set(0);
		});
		song(5400, true);
		for (int move = 0; move < 5; move++) {
			int m = move;
			s.run(mc -> Options.get("lyrics.move").set(m));
			say("{\"at\":7000,\"playing\":true}");
			s.test.waitTicks(2);
			s.real("lyrics-move-" + move);
		}
		s.run(mc -> Options.get("lyrics").options.forEach(o -> o.set(o.usual)));
		check(s.ask(mc -> Lyrics.status()).length() > 10, "the menu says what goes on");
		say("{\"song\":null}");
		double off = cost("without a song");
		song(3000, true);
		style(1, 0);
		double on = cost("with a song");
		s.run(mc -> Options.get("lyrics").set(0));
		System.out.printf("LOOM cost lyrics: %.2f ms more per picture%n", on - off);
		check(on - off < 0.6, "lyrics are cheap");
	}
	/** With the real launcher code and whatever Spotify plays. Only by hand, see `stand_in_for_the_launcher`. */
	void live() {
		style(1, 0);
		world.getServer().runCommand("time set 13200");
		world.getServer().runCommand("execute as @a at @s run tp @s ~ ~ ~ 0 -14");
		for (int i = 0; i < 4; i++) {
			s.test.waitTicks(70);
			s.real("live-" + i);
		}
		check(loom.client.Bridge.open(), "the launcher is still there");
		System.out.println("LOOM live known: " + !s.ask(mc -> Lyrics.status()).startsWith("Play a song"));
	}
	private double cost(String what) {
		s.run(mc -> {
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(260);
		});
		s.test.waitTicks(45);
		int fps = s.ask(mc -> mc.getFps());
		System.out.printf("LOOM cost lyrics %s: %d fps%n", what, fps);
		return 1000.0 / fps;
	}
}
