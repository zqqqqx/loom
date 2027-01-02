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
	void run() {
		reading();
		Lyrics.listens = false;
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
				at(at);
				s.test.waitTicks(at == 2350 && n == 0 ? 12 : 3);
				s.real("lyrics-" + names[n] + "-" + at);
			}
		}
		world.getServer().runCommand("time set noon");
		style(0, 0);
		at(3400);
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
			mc.options.framerateLimit().set(260);
		});
		s.test.waitTicks(45);
		int fps = s.ask(mc -> mc.getFps());
		System.out.printf("LOOM cost lyrics %s: %d fps%n", what, fps);
		return 1000.0 / fps;
	}
}
