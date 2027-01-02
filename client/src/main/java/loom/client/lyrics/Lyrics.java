package loom.client.lyrics;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import loom.client.Bridge;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Shows the words of a song while they are sung: in the sky, in front of the player or flat on the screen. */
public final class Lyrics {
	private static final Option ON = Options.get("lyrics"), WHERE = Options.get("lyrics.where"), SHOW = Options.get("lyrics.show"), FONT = Options.get("lyrics.font"), COLORS = Options.get("lyrics.colors"), FIRST = Options.get("lyrics.first"), SECOND = Options.get("lyrics.second");
	private static final Option GLOW = Options.get("lyrics.glow"), SIZE = Options.get("lyrics.size"), HEIGHT = Options.get("lyrics.height"), TILT = Options.get("lyrics.tilt"), UPPER = Options.get("lyrics.upper"), LAST = Options.get("lyrics.last"), TITLE = Options.get("lyrics.title"), OFFSET = Options.get("lyrics.offset"), EDGE = Options.get("lyrics.edge");
	private static final Option MOVE = Options.get("lyrics.move"), SPEED = Options.get("lyrics.speed"), SIDE = Options.get("lyrics.side"), THIN = Options.get("lyrics.opacity"), DIM = Options.get("lyrics.dim"), GAP = Options.get("lyrics.gap"), ROW = Options.get("lyrics.row"), DARK = Options.get("lyrics.dark"), FOLLOW = Options.get("lyrics.follow");
	private static final int WORDS = 0, KARAOKE = 1, SINGLE = 2;
	private static final int SKY = 0, FRONT = 1, SCREEN = 2;
	/** How long the song card stays, in milliseconds. */
	private static final double CARD = 4800;

	/** How it looks, read from the settings once per picture. The live pictures of the menu set others for a moment. */
	record Look(int show, int font, boolean upper, int first, int second, boolean rainbow, float glow, float tilt, boolean last, int edge, int move, float speed, float opacity, float dim, float gap, float row) {
		static Look now(int[] cover) {
			int way = (int) COLORS.get();
			return new Look((int) SHOW.get(), (int) FONT.get(), UPPER.active(), way == 1 ? cover[0] : FIRST.color(-1), way == 1 ? cover[1] : SECOND.color(-1), way == 2, GLOW.number() / 100, TILT.number() / 100, LAST.active(), EDGE.active() ? DARK.color(0) : 0, (int) MOVE.get(), SPEED.number() / 100, THIN.number() / 100, DIM.number() / 100, GAP.number(), ROW.number());
		}
		Verse.Type type() {
			if (!rainbow) return new Verse.Type(font, upper, first, second, gap, row);
			float hue = System.nanoTime() / 100_000_000L % 120 / 120f;
			return new Verse.Type(font, upper, java.awt.Color.HSBtoRGB(hue, 0.45f, 1), java.awt.Color.HSBtoRGB(hue + 0.3f, 0.45f, 1), gap, row);
		}
	}
	private record Made(Song.Line line, Verse.Type type) {
		@Override
		public boolean equals(Object o) {
			return o instanceof Made m && m.line == line && m.type.equals(type);
		}
		@Override
		public int hashCode() {
			return System.identityHashCode(line) * 31 + type.hashCode();
		}
	}
	private static final Map<Made, Verse> VERSES = new LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Made, Verse> e) {
			return size() > 48;
		}
	};

	private static Song song;
	private static boolean told;
	/** 1 while music plays, 0 a moment after it stopped. */
	private static float shown;
	private static long last;
	/** Direction the words hang in, in degrees. It follows the view softly. */
	private static float yaw, pitch, goal;
	private static int line = -2, place, chosen;
	/** For the tests. */
	public static int place() {
		return place;
	}
	/** How far away words in front of the player are right now. */
	private static float room = 4;

	private Lyrics() { }

	/** Something the launcher said. Comes from another thread. */
	public static void take(JsonObject m) {
		if (m.has("song") || m.has("lyrics") || m.has("at")) Minecraft.getInstance().execute(() -> {
			if (m.has("song")) {
				if (song != null) song.close();
				song = m.get("song").isJsonObject() ? Song.of(m.getAsJsonObject("song")) : null;
				line = -2;
			} else if (song != null && m.has("at")) song.move(m.get("at").getAsDouble(), m.get("playing").getAsBoolean());
			else if (song != null && m.has("lyrics")) song.lyrics(m.get("lyrics"));
		});
	}
	/** A new connection to the launcher knows nothing yet. */
	public static void forget() {
		told = false;
	}
	public static String status() {
		if (!Bridge.open()) return "Start the game with Loom to see lyrics";
		if (song == null) return "Play a song in Spotify";
		return (song.lines == null ? "Looking for the lyrics of " : song.lines.isEmpty() ? "No lyrics for " : "") + song.title + (song.artist.isEmpty() ? "" : ", " + song.artist);
	}

	/** Once per picture, before anything is drawn. */
	public static void update() {
		boolean on = ON.active();
		if (on != told && Bridge.open()) told = Bridge.send("music", on) == on;
		if (!on) return;
		long time = System.nanoTime();
		float step = Math.min((time - last) / 1e9f, 0.1f);
		last = time;
		shown = Math.clamp(shown + (song != null && song.playing ? step : -step) / 0.35f, 0, 1);
		if (song == null) return;
		var mc = Minecraft.getInstance();
		var camera = mc.gameRenderer.mainCamera();
		int now = index(song.lines, at());
		if (now != line || chosen != (int) WHERE.get()) {
			if (line == -2) yaw = camera.yRot();
			goal = camera.yRot();
			line = now;
			place = chosen = (int) WHERE.get();
			// Below a roof there is no sky to write on.
			if (place == SKY && mc.level != null && !mc.level.canSeeSky(BlockPos.containing(camera.position()))) place = FRONT;
		}
		// Without following, a line stays where the player looked when it began.
		if (FOLLOW.active()) goal = camera.yRot();
		float off = net.minecraft.util.Mth.wrapDegrees(goal - yaw);
		// In the sky the words stay where they are until the player really looks away.
		float pull = place == SKY && FOLLOW.active() ? Math.max(0, Math.abs(off) - 24) * Math.signum(off) : off;
		yaw += pull * (1 - (float) Math.exp(-step * (place == SKY ? 3 : 9)));
		pitch += (camera.xRot() - pitch) * (1 - (float) Math.exp(-step * 9));
	}
	private static double at() {
		return song.now() + OFFSET.get() * 1000;
	}

	public static void flat(GuiGraphicsExtractor g) {
		if (!ON.active() || song == null || shown == 0 || place != SCREEN) return;
		float size = g.guiHeight() / 270f * 1.3f * SIZE.number() / 100;
		g.pose().pushMatrix();
		g.pose().translate(g.guiWidth() * (0.5f + 0.4f * SIDE.number() / 100), g.guiHeight() * (0.84f - 0.72f * HEIGHT.number() / 100));
		g.pose().scale(size);
		draw(new Ink.Flat(g), song, at(), Look.now(song.colors), shown, card());
		g.pose().popMatrix();
	}
	public static void world(SubmitNodeCollector nodes) {
		if (!ON.active() || song == null || shown == 0 || place == SCREEN) return;
		var mc = Minecraft.getInstance();
		if (mc.gui.hud.isHidden() || mc.player == null) return;
		boolean sky = place == SKY;
		// As far as the fog allows, so that mountains still stand in front of it.
		float far = sky ? Math.clamp(mc.options.getEffectiveRenderDistance() * 16 * 0.55f, 20, 90) : 4;
		float up = sky ? 8 + HEIGHT.number() * 0.55f : Math.clamp(-pitch + HEIGHT.number() * 0.4f, -80, 80);
		float way = yaw + SIDE.number() * 0.38f;
		if (!sky) {
			// Closer if there is a wall, so that it does not hide the words.
			Vec3 eye = mc.gameRenderer.mainCamera().position(), to = eye.add(Vec3.directionFromRotation(-up, way).scale(far + 0.5));
			var wall = mc.level.clip(new ClipContext(eye, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player));
			room += (Math.clamp((float) wall.getLocation().distanceTo(eye) - 0.5f, 0.6f, far) - room) * 0.2f;
			far = room;
		}
		Look look = Look.now(song.colors);
		var pose = new PoseStack();
		pose.rotate(new Quaternionf().rotationY((float) Math.toRadians(180 - way)));
		pose.rotate(new Quaternionf().rotationX((float) Math.toRadians(up)));
		pose.translate(0, 0, -far);
		lean(pose, look.tilt, line);
		float size = far * (sky ? 0.0068f : 0.0056f) * SIZE.number() / 100;
		pose.scale(size, -size, size);
		draw(new Ink.World(pose, nodes), song, at(), look, shown, card());
	}
	/** Every line hangs a little differently, and breathes. */
	private static void lean(PoseStack pose, float tilt, int seed) {
		double t = System.nanoTime() / 1e9;
		pose.rotate(new Quaternionf().rotationYXZ((float) (tilt * (0.16 * Math.sin(seed * 2.4) + 0.03 * Math.sin(t * 0.7))), (float) (tilt * (0.06 * Math.cos(seed * 1.7) + 0.02 * Math.sin(t * 0.5))), (float) (tilt * 0.05 * Math.sin(seed * 4.1))));
	}
	private static double card() {
		return TITLE.active() ? (System.nanoTime() - song.started) / 1e6 : CARD;
	}

	/** For the live pictures: a made-up song that repeats, hanging in the evening sky. */
	public static void example(PoseStack pose, SubmitNodeCollector nodes, double seconds, Object as) {
		Look look = (Look) as;
		lean(pose, look.tilt, 3);
		draw(new Ink.World(pose, nodes), EXAMPLE, seconds * 1000 % 7600, look, 1, CARD);
	}
	public static Object look() {
		return Look.now(EXAMPLE.colors);
	}
	private static final Song EXAMPLE = new Song("Loom", "", 0, 0, false, new int[] { 0xFFFF8A5C, 0xFF7FB8FF });
	static {
		EXAMPLE.lines = Song.lines(List.of(300d, 4000d, 7600d), List.of("Every word lights up", "the moment you hear it", ""), List.of(new double[0], new double[0], new double[0]));
	}

	private static int index(List<Song.Line> lines, double at) {
		if (lines == null) return -1;
		int i = -1;
		while (i + 1 < lines.size() && lines.get(i + 1).at() <= at) i++;
		return i;
	}
	/** Everything follows from the place in the song, so skipping and pausing always look right. */
	static void draw(Ink ink, Song song, double at, Look look, float shown, double card) {
		float alpha = shown * look.opacity;
		int now = index(song.lines, at);
		double first = Double.MAX_VALUE;
		if (song.lines != null) for (var l : song.lines) if (l.words().length > 0) {
			first = l.at();
			break;
		}
		if (card < CARD && at < first) card(ink, song, card, look, alpha * smooth((first - at) / 400));
		for (int i = Math.max(0, now - 2); i <= now; i++) {
			Song.Line l = song.lines.get(i);
			if (l.words().length == 0) continue;
			var type = look.type();
			Verse verse = VERSES.computeIfAbsent(new Made(l, type), m -> new Verse(l, type));
			double next = i + 1 < song.lines.size() ? song.lines.get(i + 1).at() : Double.MAX_VALUE, after = i + 2 < song.lines.size() ? song.lines.get(i + 2).at() : Double.MAX_VALUE;
			boolean follows = next - l.end() < 2200 && song.lines.get(i + 1).words().length > 0;
			if (look.show == SINGLE) single(ink, verse, at, Math.min(next, l.end() + 900), look, alpha);
			else verse(ink, verse, at, follows ? next : Math.min(next, l.end() + 1800), look.last && follows ? after : 0, look, alpha);
		}
	}

	/** `leaves` is when the line makes room, `gone` when it vanishes after waiting above the next one, 0 for at once. */
	private static void verse(Ink ink, Verse v, double at, double leaves, double gone, Look look, float alpha) {
		float away = smooth((at - leaves) / 520), up = 0, size = 1, a = alpha;
		if (away > 0) {
			if (gone > 0) {
				float end = smooth((at - gone) / 420);
				up = (v.height + 8) * away + 9 * end;
				size = 1 - 0.24f * away;
				a *= (1 - 0.68f * away) * (1 - end);
			} else {
				up = 9 * away;
				a *= (1 - away) * (1 - away);
			}
		}
		if (a < 0.02f) return;
		int order = 0;
		for (Verse.Word w : v.words) {
			if (look.show == WORDS) word(ink, w, at, size, up, a, look.glow * (1 - away), look);
			else sung(ink, w, at, v.words.getFirst().from(), order, size, up, a, look.glow * (1 - away), look);
			order += w.letters().length;
		}
	}
	/** Letter after letter falls into its place, with a flash that fades. */
	private static void word(Ink ink, Verse.Word w, double at, float size, float up, float a, float glow, Look look) {
		if (at < w.from()) return;
		int n = w.letters().length;
		double step = Math.min(30, (w.to() - w.from()) * 0.6 / n), in = 340 / look.speed;
		float flash = (float) Math.exp(-(at - w.from()) / 420), x = w.x() * size, y = w.y() * size - up;
		if (at > w.from() + step * n + in) {
			write(ink, w, x, y, size, 0, a, glow * (0.55f + flash), look.edge);
			return;
		}
		for (int i = 0; i < n; i++) {
			double k = Math.clamp((at - w.from() - step * i) / in, 0, 1);
			if (k <= 0) break;
			var l = w.letters()[i];
			Way way = Way.of(look.move, k, i);
			write(ink, l, x + (l.x() + way.x) * size, y + way.y * size, size * way.size, way.turn, a * way.alpha, glow * (0.55f + flash), look.edge);
		}
	}
	/** The whole line waits in the dark, and the voice lights it letter by letter. */
	private static void sung(Ink ink, Verse.Word w, double at, double start, int order, float size, float up, float a, float glow, Look look) {
		int n = w.letters().length;
		float x = w.x() * size, y = w.y() * size - up;
		double coming = start - 60 + order * 9;
		boolean here = at > coming + n * 9 + 320 / look.speed;
		if (here && at > w.to() + 400) {
			write(ink, w, x, y, size, 0, a, glow * (0.5f + (float) Math.exp(-(at - w.to()) / 500)), look.edge);
			return;
		}
		if (here && at < w.from() - 40) {
			write(ink, w, x, y, size, 0, a * look.dim, 0, look.edge);
			return;
		}
		for (int i = 0; i < n; i++) {
			double k = Math.clamp((at - coming - i * 9) / 320 * look.speed, 0, 1);
			if (k <= 0) break;
			double lights = w.from() + (w.to() - w.from()) * 0.85 * i / n, since = at - lights;
			float lit = smooth(since / 130), jump = since > 0 && since < 380 ? (float) Math.sin(since / 380 * Math.PI) : 0;
			var l = w.letters()[i];
			Way way = Way.of(look.move, k, i);
			write(ink, l, x + (l.x() + way.x) * size, y + way.y * size - jump * 1.5f * size, size * way.size * (1 + 0.08f * jump), way.turn, a * way.alpha * (look.dim + (1 - look.dim) * lit), glow * lit * (0.5f + jump), look.edge);
		}
	}
	/** Only the word of the moment, big. The one before flies off. */
	private static void single(Ink ink, Verse v, double at, double leaves, Look look, float alpha) {
		for (int i = 0; i < v.words.size(); i++) {
			var w = v.words.get(i);
			// It is almost gone when the next one comes.
			double until = i + 1 < v.words.size() ? Math.max(w.from() + 90, v.words.get(i + 1).from() - 110) : leaves;
			if (at < w.from() || at > until + 160) continue;
			float off = smooth((at - until) / 160), fit = Math.min(3, 120 / Math.max(20, w.width())), turn = (float) (Math.sin((v.seed + i) * 12.9898) * 0.11 * (0.3 + look.tilt));
			float size = fit * (1 - 0.45f * off), a = alpha * (1 - off) * (1 - off), flash = (float) Math.exp(-(at - w.from()) / 300), y = -34 * off;
			int n = w.letters().length;
			double step = Math.min(22, (until - w.from()) * 0.4 / n);
			float cos = (float) Math.cos(turn), sin = (float) Math.sin(turn);
			for (int c = 0; c < n; c++) {
				double k = Math.clamp((at - w.from() - step * c) / 260 * look.speed, 0, 1);
				if (k <= 0) break;
				var l = w.letters()[c];
				Way way = Way.of(look.move, k, c);
				float lx = (l.x() + way.x) * size, ly = way.y * size;
				write(ink, l, lx * cos - ly * sin, lx * sin + ly * cos + y, size * way.size, turn + way.turn, a * way.alpha, look.glow * (0.6f + flash), look.edge);
			}
		}
	}
	/** Cover, name and artist when a song begins. */
	private static void card(Ink ink, Song song, double t, Look look, float alpha) {
		float out = smooth((t - CARD + 500) / 500), a = alpha * (1 - out);
		if (a < 0.02f) return;
		Verse.Letter title = Verse.whole(song.title, look.font, Verse.mix(look.first, -1, 0.3f)), artist = Verse.whole(song.artist, look.font, -1);
		float ts = Math.min(1.5f, 130 / Math.max(1, title.width())), as = Math.min(0.85f, 130 / Math.max(1, artist.width()));
		float picture = song.cover == null ? 0 : 30, gap = picture == 0 ? 0 : 8, text = Math.max(title.width() * ts, artist.width() * as), left = -(picture + gap + text) / 2, rise = -6 * out;
		if (picture > 0) {
			float k = (float) Math.clamp(t / 520, 0, 1);
			ink.picture(song.cover, left + picture / 2, rise, picture * (0.6f + 0.4f * back(k)), white(a * Math.min(1, k * 2)));
		}
		float x = left + picture + gap, k1 = smooth((t - 160) / 480), k2 = smooth((t - 300) / 480), k3 = smooth((t - 380) / 800);
		write(ink, title, x + title.width() * ts / 2 + (1 - k1) * 12, -5 + rise, ts, 0, a * k1, look.glow * 0.7f, look.edge);
		write(ink, artist, x + artist.width() * as / 2 + (1 - k2) * 12, 8 + rise, as, 0, a * k2 * 0.8f, 0, look.edge);
		// A thin line that runs out as long as the card stays.
		float rest = text * k3 * (1 - (float) Math.clamp(t / CARD, 0, 1));
		if (rest > 0.5f) ink.bar(x, 15 + rise, rest, 0.8f, Math.round(a * 200) << 24 | look.second & 0xFFFFFF);
	}

	/** With light in the shape of the letters behind it, and a thin dark edge so that it can be read in front of a bright sky. */
	private static void write(Ink ink, Verse.Piece p, float x, float y, float size, float turn, float a, float glow, int edge) {
		if (a < 0.02f) return;
		if (p instanceof Verse.Word w && w.spaced()) {
			for (var l : w.letters()) write(ink, l, x + l.x() * size, y, size, turn, a, glow, edge);
			return;
		}
		int light = Verse.mix(p.color(), -1, 0.1f) & 0xFFFFFF, soft = Math.round(Math.min(1, a * glow * 0.3f) * 255), near = Math.round(Math.min(1, a * glow * 0.22f) * 255);
		if (soft > 1) {
			if (p instanceof Verse.Word w) for (var l : w.letters()) ink.light(x + l.x() * size, y, (l.width() + 15) * size, 27 * size, soft << 24 | light, 14);
			else ink.light(x, y, (p.width() + 15) * size, 27 * size, soft << 24 | light, 14);
		}
		// Letters thinner than a tenth are not drawn by the game.
		if (near > 25) around(ink, p, x, y, 0.8f * size, size, turn, near << 24 | light, 7);
		int dark = Math.round(a * a * 0.3f * (1 - 0.6f * Math.min(1, glow)) * 255);
		if (edge != 0 && dark > 25) around(ink, p, x, y + 0.25f * size, 0.6f * size, size, turn, dark << 24 | edge & 0xFFFFFF, 1);
		ink.text(p.text(), p.width(), x, y, size, turn, white(a), 0);
	}
	private static void around(Ink ink, Verse.Piece p, float x, float y, float far, float size, float turn, int color, int layer) {
		for (int i = 0; i < 6; i++) ink.text(p.plain(), p.width(), x + OFFSETS[i * 2] * far, y + OFFSETS[i * 2 + 1] * far, size, turn, color, layer + i);
	}
	private static final float[] OFFSETS = new float[12];
	static {
		for (int i = 0; i < 6; i++) {
			OFFSETS[i * 2] = (float) Math.cos(i * Math.PI / 3);
			OFFSETS[i * 2 + 1] = (float) Math.sin(i * Math.PI / 3);
		}
	}
	private static int white(float a) {
		return Math.round(Math.clamp(a, 0, 1) * 255) << 24 | 0xFFFFFF;
	}
	private static float smooth(double t) {
		float k = (float) Math.clamp(t, 0, 1);
		return k * k * (3 - 2 * k);
	}
	/** How a letter comes in: where it is beside its place, its size, turn and strength. */
	private record Way(float x, float y, float size, float turn, float alpha) {
		private static final Way THERE = new Way(0, 0, 1, 0, 1);

		static Way of(int kind, double k, int i) {
			if (k >= 1) return THERE;
			float e = back(k), left = 1 - (float) k, rest = left * left * left, side = i % 2 == 0 ? -1 : 1, alpha = Math.min(1, (float) k * 2);
			return switch (kind) {
				case 0 -> new Way(0, (1 - e) * 9, 1 + 0.4f * left * left, left * left * 0.25f * side, alpha);
				case 1 -> new Way(0, 0, 0.2f + 0.8f * e, rest * 0.5f * side, alpha);
				case 2 -> new Way(-22 * rest, 0, 1, 0, smooth(k));
				case 3 -> new Way(0, 0, 1, 0, smooth(k));
				// From all around, every letter from its own side.
				default -> new Way((float) Math.cos(i * 2.4) * 34 * rest, (float) Math.sin(i * 2.4) * 24 * rest, 1 + 0.9f * rest, rest * 1.6f * side, smooth(k));
			};
		}
	}
	/** Goes a little too far and comes back. */
	private static float back(double t) {
		double k = t - 1;
		return (float) (1 + 2.3 * k * k * k + 1.3 * k * k);
	}
}
