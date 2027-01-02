package loom.client.lyrics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import loom.client.Game;
import loom.client.Loom;
import net.minecraft.resources.Identifier;

/** What is playing right now, as the launcher told it. */
public final class Song {
	/** One line with the start of each word, and when its singing ends. All in milliseconds of the song. */
	public record Line(double at, String[] words, double[] times, double end) { }

	private static int count;
	public final String title, artist;
	/** The two strongest colors of the cover. */
	public final int[] colors;
	/** Null as long as the launcher is looking for them, empty if there are none. */
	public List<Line> lines;
	Identifier cover;
	private Runnable release = () -> { };
	private final double length;
	private double at;
	boolean playing;
	private long since = System.nanoTime();
	final long started = since;

	public Song(String title, String artist, double length, double at, boolean playing, int[] colors) {
		this.title = title;
		this.artist = artist;
		this.length = length;
		this.at = at;
		this.playing = playing;
		this.colors = colors;
	}
	static Song of(JsonObject o) {
		int[] colors = { 0xFFFFFFFF, 0xFFC8D2E6 };
		if (o.has("colors") && o.get("colors").isJsonArray()) for (int i = 0; i < 2; i++) colors[i] = 0xFF000000 | o.getAsJsonArray("colors").get(i).getAsInt();
		var song = new Song(o.get("title").getAsString(), o.get("artist").getAsString(), o.get("length").getAsDouble(), o.get("at").getAsDouble(), o.get("playing").getAsBoolean(), colors);
		if (o.has("cover") && o.get("cover").isJsonPrimitive()) song.picture(Base64.getDecoder().decode(o.get("cover").getAsString()));
		return song;
	}
	private void picture(byte[] png) {
		try {
			var name = Identifier.fromNamespaceAndPath("loom", "cover/" + count++);
			release = Game.picture(name, NativeImage.read(png));
			cover = name;
		} catch (IOException e) {
			Loom.LOG.info("The cover cannot be shown: {}", e.toString());
		}
	}
	void close() {
		release.run();
		cover = null;
	}

	void move(double to, boolean plays) {
		at = to;
		playing = plays;
		since = System.nanoTime();
	}
	/** Where the song is now. */
	double now() {
		double now = at + (playing ? (System.nanoTime() - since) / 1e6 : 0);
		return length > 0 ? Math.min(now, length) : now;
	}

	void lyrics(JsonElement from) {
		lines = new ArrayList<>();
		if (!from.isJsonArray()) return;
		List<Double> starts = new ArrayList<>();
		List<String> texts = new ArrayList<>();
		List<double[]> known = new ArrayList<>();
		for (JsonElement e : from.getAsJsonArray()) {
			var line = e.getAsJsonArray();
			starts.add(line.get(0).getAsDouble());
			texts.add(line.get(1).getAsString().strip());
			known.add(line.get(2).getAsJsonArray().asList().stream().mapToDouble(JsonElement::getAsDouble).toArray());
		}
		lines = lines(starts, texts, known);
	}
	/** Words without their own time get one from how long they take to sing, at the pace of this song. */
	static List<Line> lines(List<Double> starts, List<String> texts, List<double[]> known) {
		int n = starts.size();
		double[] room = new double[n], length = new double[n];
		List<Double> paces = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			room[i] = Math.clamp((i + 1 < n ? starts.get(i + 1) : starts.get(i) + 5000) - starts.get(i), 200, 8000);
			for (String w : words(texts.get(i))) length[i] += sung(w);
			// Short lines and long pauses say nothing about the pace.
			if (length[i] >= 4 && room[i] < 7000) paces.add(room[i] * 0.85 / length[i]);
		}
		paces.sort(null);
		double pace = paces.isEmpty() ? 240 : Math.clamp(paces.get(paces.size() / 2), 110, 380);
		List<Line> out = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			String[] words = words(texts.get(i));
			double start = starts.get(i), all = Math.min(Math.max(length[i] * pace, room[i] < 4500 ? room[i] * 0.55 : 0), room[i] * 0.92), part = 0;
			double[] times = new double[words.length];
			for (int w = 0; w < words.length; w++) {
				times[w] = start + (length[i] == 0 ? 0 : part / length[i] * all);
				part += sung(words[w]);
			}
			double end = start + all;
			if (known.get(i).length == words.length && words.length > 0) {
				times = known.get(i);
				end = Math.min(start + room[i], times[words.length - 1] + sung(words[words.length - 1]) * pace);
			}
			out.add(new Line(start, words, times, Math.max(end, start + 150)));
		}
		return out;
	}
	private static String[] words(String text) {
		return Arrays.stream(text.split("\\s+")).filter(w -> !w.isEmpty()).toArray(String[]::new);
	}
	/** About how many beats a word takes: its groups of vowels, and a breath after a comma. */
	private static double sung(String word) {
		double beats = 0.4;
		boolean before = false;
		for (char c : word.toCharArray()) {
			boolean vowel = "aeiouyäöüáàâãéèêëíìîïóòôõúùûıаеёиоуыэюя".indexOf(Character.toLowerCase(c)) >= 0;
			if (vowel && !before) beats++;
			before = vowel;
		}
		if (beats < 1) beats = Math.max(1, word.length() * 0.45);
		return ",.!?;)".indexOf(word.charAt(word.length() - 1)) >= 0 ? beats + 0.5 : beats;
	}
}
