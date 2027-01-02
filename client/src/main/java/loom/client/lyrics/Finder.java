package loom.client.lyrics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Looks for the words of a song on LRCLIB, and reads them. */
public final class Finder {
	private static final String API = "https://lrclib.net/api/";
	private static final Pattern STAMP = Pattern.compile("\\G\\s*\\[(\\d{1,3}):(\\d{1,2}(?:[.:]\\d{1,3})?)]"), WORD = Pattern.compile("<(\\d{1,3}):(\\d{1,2}(?:[.:]\\d{1,3})?)>");
	/** Another edition often only ends later. With more seconds than this it is another recording. */
	private static final double OFF = 15;

	private Finder() { }

	/** Empty if nobody wrote them down with times. */
	static List<Song.Line> find(Windows.Track t) throws IOException, InterruptedException {
		try (var web = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
			String artist = t.artist().split("[,;]")[0].strip();
			double seconds = t.length() / 1000.0;
			JsonElement exact = ask(web, "get", "track_name", t.title(), "artist_name", artist, "album_name", t.album(), "duration", Long.toString(Math.round(seconds)));
			var lines = synced(exact);
			if (!lines.isEmpty()) return lines;
			return best(ask(web, "search", "track_name", plain(t.title()), "artist_name", artist), plain(t.title()), seconds);
		}
	}
	/** The one with the right name whose length fits best. */
	public static List<Song.Line> best(JsonElement all, String title, double seconds) {
		if (!(all instanceof JsonArray list)) return List.of();
		return list.asList().stream().map(JsonElement::getAsJsonObject)
			.filter(o -> plain(text(o, "trackName")).equalsIgnoreCase(title) && off(o, seconds) <= OFF)
			.sorted(Comparator.comparingDouble(o -> off(o, seconds))).map(Finder::synced).filter(l -> !l.isEmpty()).findFirst().orElse(List.of());
	}
	private static double off(JsonObject o, double seconds) {
		if (seconds <= 0) return 0;
		return o.has("duration") && o.get("duration").isJsonPrimitive() ? Math.abs(o.get("duration").getAsDouble() - seconds) : 99;
	}
	private static String text(JsonObject o, String name) {
		return o.has(name) && o.get(name).isJsonPrimitive() ? o.get(name).getAsString() : "";
	}
	private static List<Song.Line> synced(JsonElement e) {
		return e instanceof JsonObject o ? parse(text(o, "syncedLyrics")) : List.of();
	}
	private static JsonElement ask(HttpClient web, String path, String... with) throws IOException, InterruptedException {
		var url = new StringBuilder(API + path);
		for (int i = 0; i < with.length; i += 2) url.append(i == 0 ? '?' : '&').append(with[i]).append('=').append(URLEncoder.encode(with[i + 1], StandardCharsets.UTF_8));
		var answer = web.send(HttpRequest.newBuilder(URI.create(url.toString())).timeout(Duration.ofSeconds(20)).header("User-Agent", "zqqqqx/loom").build(), HttpResponse.BodyHandlers.ofString());
		if (answer.statusCode() == 400 || answer.statusCode() == 404) return new JsonArray();
		if (answer.statusCode() != 200) throw new IOException("LRCLIB answered with " + answer.statusCode());
		try {
			return JsonParser.parseString(answer.body());
		} catch (RuntimeException e) {
			throw new IOException(e);
		}
	}
	/** The name without "- Remastered 2011" or "(feat. Somebody)". */
	public static String plain(String title) {
		int end = title.length();
		for (String s : new String[] { " - ", " \u2013 ", " (", " [" }) {
			int at = title.indexOf(s);
			if (at > 0) end = Math.min(end, at);
		}
		return title.substring(0, end).strip();
	}

	/** Lines like `[00:12.30] Hello <00:12.80> world`. Returned in order. */
	public static List<Song.Line> parse(String text) {
		record Raw(double at, String text, double[] words) { }
		List<Raw> out = new ArrayList<>();
		for (String line : text.split("\\R")) {
			List<Double> starts = new ArrayList<>();
			Matcher m = STAMP.matcher(line);
			int end = 0;
			while (m.find()) {
				starts.add(time(m));
				end = m.end();
			}
			if (starts.isEmpty()) continue;
			String rest = line.substring(end);
			Matcher w = WORD.matcher(rest);
			var words = new StringBuilder();
			List<Double> times = new ArrayList<>();
			double at = starts.getFirst();
			int from = 0;
			boolean known = false;
			while (true) {
				boolean more = w.find();
				for (String s : rest.substring(from, more ? w.start() : rest.length()).strip().split("\\s+")) if (!s.isEmpty()) {
					words.append(words.isEmpty() ? "" : " ").append(s);
					times.add(at);
				}
				if (!more) break;
				known = true;
				at = time(w);
				from = w.end();
			}
			// A chorus that comes again has more than one time.
			for (double s : starts) out.add(new Raw(s, words.toString(), known ? times.stream().mapToDouble(t -> t - starts.getFirst() + s).toArray() : new double[0]));
		}
		out.sort(Comparator.comparingDouble(Raw::at));
		return Song.lines(out.stream().map(Raw::at).toList(), out.stream().map(Raw::text).toList(), out.stream().map(Raw::words).toList());
	}
	private static double time(Matcher m) {
		return Integer.parseInt(m.group(1)) * 60_000.0 + Double.parseDouble(m.group(2).replace(':', '.').toLowerCase(Locale.ROOT)) * 1000;
	}
}
