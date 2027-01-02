package loom.test;

import static loom.test.Steps.check;

import com.google.gson.JsonParser;
import java.util.List;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import loom.client.Options;
import loom.client.lyrics.Cover;
import loom.client.lyrics.Finder;
import loom.client.lyrics.Lyrics;
import loom.client.lyrics.Song;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** A made-up song, told the way the launcher does it. */
final class LyricsTest {
	private final Steps s;
	private final TestSingleplayerContext world;

	LyricsTest(Steps s, TestSingleplayerContext world) {
		this.s = s;
		this.world = world;
	}
	private void song(int at, boolean lyrics) {
		s.run(mc -> {
			Lyrics.play(new Song("Paper Lanterns", "The Test Band", 60000, at, true, new Cover(cover(), 0xFFFF6A5A, 0xFF7FB8FF)));
			if (lyrics) Lyrics.lines(Finder.parse("[00:02.00]Paper lanterns over the quiet sea\n[00:05.20]carry every little thing we said to somewhere far and bright\n[00:09.50]\n[00:20.00]<00:20.00>Slowly <00:20.90>now"));
		});
		s.test.waitTick();
	}
	private void at(int at) {
		s.run(mc -> Lyrics.move(at, true));
		s.test.waitTick();
	}
	private static byte[] cover() {
		var image = new java.awt.image.BufferedImage(96, 96, java.awt.image.BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < 96; y++) for (int x = 0; x < 96; x++) image.setRGB(x, y, Color.HSBtoRGB((x + y) / 400f, 0.7f, Math.hypot(x - 48, y - 40) < 22 ? 1 : 0.5f));
		var out = new ByteArrayOutputStream();
		try {
			javax.imageio.ImageIO.write(image, "png", out);
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
		return out.toByteArray();
	}
	/** What is read from the page, without the page. */
	private static void reading() {
		var lines = Finder.parse("[ar: Somebody]\n[00:20.5][00:05.25] Chorus here\r\n[00:01.00]<00:01.00> One <00:01.50> two three\n[00:09.1]\nno time");
		check(lines.stream().map(l -> (int) l.at() + ":" + String.join(" ", l.words())).toList().equals(List.of("1000:One two three", "5250:Chorus here", "9100:", "20500:Chorus here")), "lines get their times and come in order");
		check(lines.getFirst().times()[1] == 1500 && lines.get(1).times()[1] > 5250, "words keep their own time or get one");
		check(Finder.plain("Song - Remastered 2011").equals("Song") && Finder.plain("Song (feat. Me) [Live]").equals("Song") && Finder.plain("(I Can't)").equals("(I Can't)"), "names are searched without their extras");
		// Spotify says 140 seconds where the page says 149. That is the same song, a remix or a much longer one is not.
		var found = JsonParser.parseString("[{\"trackName\":\"Song Remix\",\"duration\":140,\"syncedLyrics\":\"[00:01.00]wrong\"},{\"trackName\":\"Song\",\"duration\":185,\"syncedLyrics\":\"[00:01.00]long\"},{\"trackName\":\"Song\",\"duration\":148,\"syncedLyrics\":null},{\"trackName\":\"song (Album)\",\"duration\":149,\"syncedLyrics\":\"[00:01.00]right\"}]");
		check(Finder.best(found, "Song", 140.5).getFirst().words()[0].equals("right") && Finder.best(found, "Song", 100).isEmpty(), "another edition of the same song is found");
		int[] pixels = new int[6000];
		java.util.Arrays.fill(pixels, 0xFF808080);
		java.util.Arrays.fill(pixels, 0, 600, 0xFF780A0A);
		java.util.Arrays.fill(pixels, 600, 900, 0xFF0A145A);
		int[] c = Cover.colors(pixels);
		check((c[0] >> 16 & 255) == 255 && (c[0] & 255) < 110 && (c[1] & 255) == 255 && (c[1] >> 16 & 255) < 110, "a cover gives two different readable colors");
	}
	private void style(int n, int where) {
		s.run(mc -> {
			var lyrics = Options.get("lyrics");
			lyrics.set(1);
			lyrics.styles.get(n).use();
			Options.get("lyrics.where").set(where);
		});
	}
	private void turn(int yaw, int pitch) {
		world.getServer().runCommand("execute as @a at @s run tp @s ~ ~ ~ " + yaw + " " + pitch);
		s.test.waitTicks(4);
	}
	private int place() {
		return s.ask(mc -> Lyrics.place());
	}
	private void places() {
		// The sky: a line stays where it began, and what stands there covers it.
		style(0, 0);
		song(3000, true);
		s.test.waitTicks(3);
		float before = s.ask(mc -> Lyrics.direction());
		turn(70, -14);
		check(place() == 0 && s.ask(mc -> Lyrics.direction()) == before, "a line in the sky stays where it is");
		at(5400);
		check(Math.abs(s.ask(mc -> Lyrics.direction()) - 70) < 1, "the next one comes where the player looks now");
		world.getServer().runCommand("execute at @a rotated 70 0 run fill ^-3 ^ ^40 ^3 ^30 ^40 minecraft:stone");
		at(7400);
		s.test.waitTicks(8);
		s.real("lyrics-behind");
		world.getServer().runCommand("execute at @a rotated 70 0 run fill ^-3 ^ ^40 ^3 ^30 ^40 minecraft:air");
		// A roof hides the sky.
		world.getServer().runCommand("execute at @a run setblock ~ ~4 ~ minecraft:stone");
		s.test.waitTicks(10);
		song(3000, true);
		s.test.waitTicks(2);
		check(place() == 1, "below a roof the words come closer");
		world.getServer().runCommand("execute at @a run setblock ~ ~4 ~ minecraft:air");
		s.test.waitTicks(10);
		// In the world, seen from the front, from the side and from behind.
		turn(0, 0);
		style(1, 3);
		song(3600, true);
		s.test.waitTicks(3);
		check(place() == 3, "words stand in the world");
		s.real("lyrics-world");
		world.getServer().runCommand("execute as @a at @s run tp @s ~5 ~ ~2 50 0");
		at(3600);
		s.test.waitTicks(4);
		s.real("lyrics-world-side");
		world.getServer().runCommand("execute as @a at @s run tp @s ~-5 ~ ~10 180 0");
		at(3600);
		s.test.waitTicks(4);
		s.real("lyrics-world-behind");
		world.getServer().runCommand("execute as @a at @s run tp @s ~ ~ ~-12 0 0");
		s.test.waitTicks(4);
		// A fight brings them in front of the player, and the switch keeps them where they are.
		song(1000, true);
		s.run(mc -> loom.client.pvp.Fight.hurt(mc.player.getId(), mc.player.getId() + 1));
		at(2100);
		check(place() == 1, "a fight brings the words in front of the player");
		s.run(mc -> Options.get("lyrics.fight").set(0));
		at(5300);
		check(place() == 3, "but only if wanted");
		// On the screen: where the HUD editor puts them.
		for (int where : new int[] { 2, 4 }) {
			style(0, where);
			song(3300, true);
			s.test.waitTicks(10);
			check(place() == where, "words are on the screen");
			s.real(where == 2 ? "lyrics-screen" : "lyrics-bar");
		}
		s.run(mc -> Lyrics.stop());
		for (int where : new int[] { 2, 4 }) {
			style(0, where);
			s.test.setScreen(() -> new loom.client.ui.HudScreen(null));
			s.test.waitTicks(20);
			s.shot("lyrics-editor-" + where);
			s.test.setScreen(() -> null);
		}
		// The menu: every look and every font shows what it is.
		style(0, 0);
		s.test.setScreen(() -> {
			var menu = new loom.client.ui.MenuScreen(null);
			for (int m = 0; m < Options.MODULES.size(); m++) {
				int line = Options.MODULES.get(m).options().indexOf(Options.get("lyrics"));
				if (line >= 0) menu.go(m, line);
			}
			return menu;
		});
		s.test.waitTicks(25);
		s.shot("lyrics-menu");
		for (int i = 0; i < 2; i++) {
			s.in.setCursorPos(1100, 700);
			s.in.scroll(-7);
			s.test.waitTicks(15);
			s.shot("lyrics-menu-" + i);
		}
		s.test.setScreen(() -> null);
		// Trying it needs no music, and even works while it is off.
		style(1, 0);
		s.run(mc -> {
			Options.get("lyrics").set(0);
			Options.get("lyrics.try").run.run();
		});
		turn(0, -14);
		s.test.waitTicks(60);
		s.real("lyrics-try");
		check(s.ask(mc -> Lyrics.here()), "the player can try it without music");
		s.test.waitTicks(230);
		check(!s.ask(mc -> Lyrics.here()), "and it ends");
	}
	void run() {
		reading();
		Lyrics.listens = false;
		world.getServer().runCommand("time set 13200");
		world.getServer().runCommand("weather clear");
		world.getServer().runCommand("execute as @a at @s run tp @s ~ ~ ~ 0 -14");
		s.test.waitTicks(10);
		// Every look at the same moments: a line begins, it is sung, the next one takes its place.
		String[] names = { "clean", "cover", "dreamy", "comic", "script", "neon", "fire", "royal", "rainbow" };
		for (int n = 0; n < names.length; n++) {
			style(n, 0);
			song(1900, true);
			for (int at : new int[] { 3100, 5500, 7600 }) {
				at(at);
				s.test.waitTicks(at == 3100 && n == 0 ? 12 : 3);
				s.real("lyrics-" + names[n] + "-" + at);
			}
		}
		places();
		world.getServer().runCommand("time set noon");
		style(0, 0);
		song(3400, true);
		s.test.waitTicks(12);
		s.real("lyrics-day");
		world.getServer().runCommand("time set 13200");
		style(1, 0);
		song(0, true);
		s.test.waitTicks(14);
		s.real("lyrics-card");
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
		style(4, 1);
		s.run(mc -> {
			Options.get("lyrics.side").set(-30);
			Options.get("lyrics.height").set(60);
			Options.get("lyrics.gap").set(3);
			Options.get("lyrics.row").set(100);
			Options.get("lyrics.dark").set(0xFF6A1030L);
			Options.get("lyrics.thick").set(100);
			Options.get("lyrics.opacity").set(80);
			Options.get("lyrics.follow").set(0);
		});
		song(5400, true);
		for (int move = 0; move < 5; move++) {
			int m = move;
			s.run(mc -> Options.get("lyrics.move").set(m));
			at(7000);
			s.test.waitTicks(2);
			s.real("lyrics-move-" + move);
		}
		s.run(mc -> Options.get("lyrics").options.forEach(o -> o.set(o.usual)));
		check(s.ask(mc -> Lyrics.status()).length() > 10, "the menu says what goes on");
		s.run(mc -> Lyrics.stop());
		double off = cost("without a song");
		song(3000, true);
		style(1, 0);
		double on = cost("with a song");
		s.run(mc -> Options.get("lyrics").set(0));
		System.out.printf("LOOM cost lyrics: %.2f ms more per picture%n", on - off);
		check(on - off < 0.6, "lyrics are cheap");
	}
	/** With whatever Spotify plays, and without a launcher. Only by hand. */
	void live() {
		style(1, 0);
		world.getServer().runCommand("time set 13200");
		world.getServer().runCommand("execute as @a at @s run tp @s ~ ~ ~ 0 -14");
		s.test.waitTicks(60);
		boolean playing = s.ask(mc -> Lyrics.playing());
		System.out.println("LOOM live playing: " + playing);
		// Paused: the real lines, as if the song went on.
		if (!playing) s.run(mc -> Lyrics.move(30000, true));
		for (int i = 0; i < 4; i++) {
			s.test.waitTicks(50);
			s.real("live-" + i);
		}
		System.out.println("LOOM live known: " + !s.ask(mc -> Lyrics.status()).startsWith("Play a song"));
	}
	private double cost(String what) {
		s.run(mc -> {
			mc.options.enableVsync().set(false);
			// Nobody touches the keyboard for long, the game would slow down.
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.framerateLimit().set(260);
		});
		s.test.waitTicks(45);
		int fps = s.ask(mc -> mc.getFps());
		System.out.printf("LOOM cost lyrics %s: %d fps%n", what, fps);
		return 1000.0 / fps;
	}
}
