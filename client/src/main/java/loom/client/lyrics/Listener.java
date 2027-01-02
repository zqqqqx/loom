package loom.client.lyrics;

import java.io.IOException;
import java.util.List;
import loom.client.Loom;
import net.minecraft.client.Minecraft;

/** Follows Spotify in the background while lyrics are on. */
final class Listener {
	/** Smaller differences are only how exactly Spotify tells its time. */
	private static final double JUMP = 250;
	private static volatile boolean wanted, running;
	/** The song that plays, so that late answers for the one before are not shown. */
	private static volatile Windows.Track current;

	private Listener() { }

	static synchronized void want(boolean yes) {
		wanted = yes;
		if (!yes || running || !Windows.HERE) return;
		running = true;
		Thread.ofPlatform().daemon().name("Loom lyrics").start(() -> {
			try (var windows = new Windows()) {
				listen(windows);
			} catch (IOException | RuntimeException | InterruptedException e) {
				Loom.LOG.warn("Spotify cannot be read: {}", e.toString());
				// Not tried again until the game starts anew.
				Minecraft.getInstance().execute(Lyrics::fail);
				return;
			}
			running = false;
			// Switched on again just now.
			if (wanted) want(true);
		});
	}
	private static void listen(Windows windows) throws IOException, InterruptedException {
		Windows.Track before = null;
		Windows.Now last = null;
		int problems = 0;
		current = null;
		while (wanted) {
			Windows.Now now;
			try {
				now = windows.now();
				problems = 0;
			} catch (IOException e) {
				// While Spotify closes or changes the song, Windows sometimes has no answer.
				if (++problems > 40) throw e;
				Thread.sleep(250);
				continue;
			}
			if (now == null) {
				if (current != null) Minecraft.getInstance().execute(Lyrics::stop);
				current = before = null;
				last = null;
			} else if (!now.track().equals(current)) {
				// Name, artist and length do not change at the same moment. Only what stays the same counts.
				if (now.track().equals(before)) {
					current = before;
					last = now;
					begin(windows, now);
				}
				before = now.track();
			} else {
				double should = last.at() + (last.playing() ? (now.read() - last.read()) / 1e6 : 0);
				if (now.playing() != last.playing() || Math.abs(now.at() - should) > JUMP) {
					last = now;
					Windows.Now n = now;
					Minecraft.getInstance().execute(() -> Lyrics.move(at(n), n.playing()));
				}
			}
			Thread.sleep(200);
		}
		current = null;
		Minecraft.getInstance().execute(Lyrics::stop);
	}
	/** Where the song is by now, a moment after it was read. */
	private static double at(Windows.Now n) {
		return n.at() + (n.playing() ? (System.nanoTime() - n.read()) / 1e6 : 0);
	}
	private static void begin(Windows windows, Windows.Now now) {
		Windows.Track track = now.track();
		Cover cover = null;
		try {
			cover = Cover.of(windows.cover());
		} catch (IOException | RuntimeException e) {
			Loom.LOG.info("No cover: {}", e.toString());
		}
		Cover c = cover;
		Minecraft.getInstance().execute(() -> Lyrics.play(new Song(track.title(), track.artist(), track.length(), at(now), now.playing(), c)));
		Thread.ofVirtual().name("Loom lyrics search").start(() -> {
			List<Song.Line> lines = null;
			for (int i = 0; i < 3 && lines == null && track.equals(current); i++) try {
				if (i > 0) Thread.sleep(3000);
				lines = Finder.find(track);
			} catch (IOException | RuntimeException e) {
				Loom.LOG.info("Lyrics: {}", e.toString());
			} catch (InterruptedException e) {
				return;
			}
			List<Song.Line> found = lines == null ? List.of() : lines;
			Loom.LOG.info("Lyrics: {} lines", found.size());
			Minecraft.getInstance().execute(() -> {
				if (track.equals(current)) Lyrics.lines(found);
			});
		});
	}
}
