package loom.client.lyrics;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import loom.client.Option;
import loom.client.Options;
import loom.client.pvp.Fight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Shows the words of a song while they are sung: in the sky, in the world, in front of the player or flat on the screen. */
public final class Lyrics {
	private static final Option ON = Options.get("lyrics"), WHERE = Options.get("lyrics.where"), FIGHT = Options.get("lyrics.fight"), SHOW = Options.get("lyrics.show"), FONT = Options.get("lyrics.font"), COLORS = Options.get("lyrics.colors"), FIRST = Options.get("lyrics.first"), SECOND = Options.get("lyrics.second");
	private static final Option GLOW = Options.get("lyrics.glow"), SIZE = Options.get("lyrics.size"), HEIGHT = Options.get("lyrics.height"), TILT = Options.get("lyrics.tilt"), BEND = Options.get("lyrics.bend"), UPPER = Options.get("lyrics.upper"), OLD = Options.get("lyrics.old"), HOLD = Options.get("lyrics.hold"), TITLE = Options.get("lyrics.title"), OFFSET = Options.get("lyrics.offset"), EDGE = Options.get("lyrics.edge"), THICK = Options.get("lyrics.thick");
	private static final Option MOVE = Options.get("lyrics.move"), SPEED = Options.get("lyrics.speed"), SIDE = Options.get("lyrics.side"), THIN = Options.get("lyrics.opacity"), DIM = Options.get("lyrics.dim"), GAP = Options.get("lyrics.gap"), ROW = Options.get("lyrics.row"), DARK = Options.get("lyrics.dark"), FOLLOW = Options.get("lyrics.follow"), CARD = Options.get("lyrics.card");
	private static final int WORDS = 0, KARAOKE = 1, SCATTERED = 2, WHOLE = 3, ROLLING = 4;
	private static final int SKY = 0, FRONT = 1, SCREEN = 2, WORLD = 3, BAR = 4;

	/** How it looks, read from the settings once per picture. The live pictures of the menu set others for a moment. */
	record Look(int show, int font, boolean upper, int first, int second, boolean rainbow, float glow, float tilt, float bend, int old, double hold, int edge, int move, float speed, float opacity, float dim, float gap, float row, double card) {
		static Look now(int[] cover) {
			int way = (int) COLORS.get();
			return new Look((int) SHOW.get(), (int) FONT.get(), UPPER.active(), way == 1 ? cover[0] : FIRST.color(-1), way == 1 ? cover[1] : SECOND.color(-1), way == 2, GLOW.number() / 100, TILT.number() / 100, BEND.number() / 100, (int) OLD.get(), HOLD.get() * 1000, EDGE.active() ? Math.round(THICK.number() * 2.55f) << 24 | DARK.color(0) & 0xFFFFFF : 0, (int) MOVE.get(), SPEED.number() / 100, THIN.number() / 100, DIM.number() / 100, GAP.number(), ROW.number(), TITLE.active() ? CARD.get() * 1000 : 0);
		}
		Verse.Type type() {
			return new Verse.Type(font, upper, first, second, gap, row, rainbow ? System.nanoTime() / 100_000_000L % 80 / 80f : -1);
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

	/** Where a line hangs: in a direction of the sky, or somewhere in the world. Lines one after another share it. */
	private record Spot(int place, float yaw, Vec3 at) { }
	private static final Spot BEFORE = new Spot(FRONT, 0, Vec3.ZERO);

	/** What is heard, what the player tries out, and the one of them that is shown. */
	private static Song heard, trial, song;
	private static boolean told, failed;
	/** Tests play their own songs. */
	public static boolean listens = true;
	/** 1 while music plays, 0 a moment after it stopped. */
	private static float shown;
	private static long last;
	/** Direction of the words in front of the player, in degrees. It follows the view softly. */
	private static float yaw, pitch, goal;
	private static int line = -2, chosen;
	private static final Map<Integer, Spot> SPOTS = new HashMap<>();
	public static boolean playing() {
		return heard != null && heard.playing;
	}
	/** For the tests: where the line of the moment is, and its direction. */
	public static int place() {
		return chosen == SCREEN || chosen == BAR ? chosen : spot(line).place;
	}
	public static float direction() {
		return spot(line).yaw;
	}
	/** How far away words in front of the player are right now. */
	private static float room = 4;

	private Lyrics() { }

	public static void play(Song next) {
		stop();
		heard = next;
		show();
	}
	public static void stop() {
		if (heard != null) heard.close();
		heard = null;
		show();
	}
	private static void show() {
		Song next = trial != null ? trial : heard;
		if (next == song) return;
		song = next;
		line = -2;
		SPOTS.clear();
	}
	/** A few made-up lines with the player's own settings, also without music. */
	public static void tryOut() {
		trial = new Song(EXAMPLE.title, "", 0, 0, true, new Cover(new byte[0], EXAMPLE.colors[0], EXAMPLE.colors[1]));
		trial.lines = EXAMPLE.lines;
		show();
	}
	public static void move(double at, boolean playing) {
		if (heard != null) heard.move(at, playing);
	}
	public static void lines(List<Song.Line> lines) {
		if (heard != null) heard.lines = lines;
	}
	static void fail() {
		failed = true;
	}
	public static String status() {
		if (!Windows.HERE) return "Only on Windows";
		if (failed) return "Windows does not say what Spotify plays";
		if (!ON.active()) return "Shows the words of what you hear in Spotify";
		if (heard == null) return "Play a song in Spotify";
		return (heard.lines == null ? "Looking for the lyrics of " : heard.lines.isEmpty() ? "No lyrics for " : "") + heard.title + (heard.artist.isEmpty() ? "" : ", " + heard.artist);
	}

	/** Once per picture, before anything is drawn. */
	public static void update() {
		boolean on = ON.active();
		if (on != told) {
			told = on;
			if (listens) Listener.want(on);
		}
		if (trial != null && trial.now() > TRIAL) {
			trial = null;
			show();
		}
		if (!on && trial == null) return;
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
			Spot before = chosen == (int) WHERE.get() ? spot(line) : BEFORE;
			if (before == BEFORE) SPOTS.clear();
			chosen = (int) WHERE.get();
			line = now;
			SPOTS.keySet().removeIf(i -> i > now || i < now - 12);
			if (mc.level != null && mc.player != null) SPOTS.put(now, hang(mc, camera.position(), camera.yRot(), before));
		}
		// Without following, a line stays where the player looked when it began.
		if (FOLLOW.active()) goal = camera.yRot();
		yaw += net.minecraft.util.Mth.wrapDegrees(goal - yaw) * (1 - (float) Math.exp(-step * 9));
		pitch += (camera.xRot() - pitch) * (1 - (float) Math.exp(-step * 9));
	}
	private static Spot spot(int line) {
		return SPOTS.getOrDefault(line, SPOTS.getOrDefault(Lyrics.line, BEFORE));
	}
	/** Chooses the place for a new line. It joins the one before as long as the player still looks there. */
	private static Spot hang(Minecraft mc, Vec3 eye, float look, Spot before) {
		int place = chosen;
		if (place != SKY && place != WORLD || FIGHT.active() && Fight.busy()) return new Spot(FRONT, look, Vec3.ZERO);
		if (place == SKY) {
			// Below a roof there is no sky to write on.
			if (!mc.level.canSeeSky(BlockPos.containing(eye))) return new Spot(FRONT, look, Vec3.ZERO);
			return before.place == SKY && Math.abs(net.minecraft.util.Mth.wrapDegrees(look - before.yaw)) < 28 ? before : new Spot(SKY, look, Vec3.ZERO);
		}
		if (before.place == WORLD) {
			Vec3 to = before.at.subtract(eye);
			double far = to.horizontalDistance(), off = net.minecraft.util.Mth.wrapDegrees(look - Math.toDegrees(Math.atan2(-to.x, to.z)));
			if (far > 2 && far < 14 && Math.abs(off) < 42) return before;
		}
		Vec3 ahead = Vec3.directionFromRotation(0, look);
		var wall = mc.level.clip(new ClipContext(eye, eye.add(ahead.scale(7)), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player));
		return new Spot(WORLD, look, eye.add(ahead.scale(Math.clamp(wall.getLocation().distanceTo(eye) - 0.6, 0.8, 6.4))));
	}
	private static double at() {
		return song.now() + OFFSET.get() * 1000;
	}

	/** Whether it is a part of the screen, which the HUD editor can move. */
	public static boolean flat() {
		return (ON.active() || trial != null) && (WHERE.get() == SCREEN || WHERE.get() == BAR);
	}
	public static void toScreen() {
		if (WHERE.get() != BAR) WHERE.set(SCREEN);
	}
	/** Something to see right now. */
	public static boolean here() {
		return song != null && shown > 0;
	}
	/** In pixels of the font. */
	public static float wide() {
		return WHERE.get() == BAR ? LONG : 1.7f * Math.max(160, ROW.number());
	}
	public static float high() {
		return WHERE.get() == BAR ? 24 : 1.7f * (SHOW.get() == ROLLING || SHOW.get() == SCATTERED ? 100 : 32 + 15 * Math.min(3, OLD.number()));
	}
	/** Draws into a box of that size, with its corner at zero. */
	public static void part(GuiGraphicsExtractor g, boolean sample) {
		Song s = sample ? EXAMPLE : song;
		double at = sample ? System.nanoTime() / 1e6 % TRIAL : at(), card = sample ? Double.MAX_VALUE : card();
		Look look = Look.now(s.colors);
		Ink ink = new Ink.Flat(g);
		if (WHERE.get() == BAR) {
			bar(ink, s, at, look, (sample ? 1 : shown) * look.opacity);
			return;
		}
		g.pose().pushMatrix();
		g.pose().translate(wide() / 2, SHOW.get() == ROLLING || SHOW.get() == SCATTERED ? high() / 2 : high() - 27);
		g.pose().scale(1.7f);
		Ink bent = Ink.bent(ink, look.bend);
		draw(i -> bent, i -> null, s, at, look, sample ? 1 : shown, card);
		g.pose().popMatrix();
	}
	public static void world(SubmitNodeCollector nodes) {
		if (song == null || shown == 0 || !ON.active() && trial == null || chosen == SCREEN || chosen == BAR) return;
		var mc = Minecraft.getInstance();
		if (mc.gui.hud.isHidden() || mc.player == null) return;
		Look look = Look.now(song.colors);
		draw(i -> Ink.bent(new Ink.World(pose(mc, spot(i), i, look), nodes), look.bend), Lyrics::spot, song, at(), look, shown, card());
	}
	private static PoseStack pose(Minecraft mc, Spot spot, int line, Look look) {
		var pose = new PoseStack();
		Vec3 eye = mc.gameRenderer.mainCamera().position();
		float size = SIZE.number() / 100;
		if (spot.place == WORLD) {
			Vec3 to = spot.at.subtract(eye).add(0, HEIGHT.number() * 0.025 - 0.2, 0).add(Vec3.directionFromRotation(0, spot.yaw + 90).scale(SIDE.number() * 0.03));
			pose.translate(to.x, to.y, to.z);
			// Who walks around it can still read it.
			boolean behind = to.dot(Vec3.directionFromRotation(0, spot.yaw)) < 0;
			pose.rotate(new Quaternionf().rotationY((float) Math.toRadians(behind ? -spot.yaw : 180 - spot.yaw)));
			size *= 0.042f;
		} else {
			boolean sky = spot.place == SKY;
			float up = sky ? 9 + HEIGHT.number() * 0.5f : Math.clamp(-pitch + HEIGHT.number() * 0.4f, -80, 80), way = (sky ? spot.yaw : yaw) + SIDE.number() * 0.38f, far = sky ? sky(mc, eye, up) : front(mc, eye, up, way);
			pose.rotate(new Quaternionf().rotationY((float) Math.toRadians(180 - way)));
			pose.rotate(new Quaternionf().rotationX((float) Math.toRadians(up)));
			pose.translate(0, 0, -far);
			size *= far * (sky ? 0.0075f : 0.0056f);
		}
		lean(pose, look.tilt, line);
		pose.scale(size, -size, size);
		return pose;
	}
	/** As far as even the ends of a long row stay out of the fog, so that trees and mountains stand in front of it, but still below the clouds. */
	private static float sky(Minecraft mc, Vec3 eye, float up) {
		var level = mc.gameRenderer.gameRenderState().levelRenderState;
		var fog = level.cameraRenderState.fogData;
		float far = Math.min(mc.options.getEffectiveRenderDistance() * 16 * 0.74f, Math.max(24, fog.environmentalStart + (fog.environmentalEnd - fog.environmentalStart) * 0.35f));
		double clouds = level.cloudHeight - 6 - eye.y;
		if (clouds > 20) far = (float) Math.min(far, Math.max(64, clouds / Math.sin(Math.toRadians(Math.min(88, up + 14)))));
		return far;
	}
	/** Closer if there is a wall, so that it does not hide the words. */
	private static float front(Minecraft mc, Vec3 eye, float up, float way) {
		Vec3 to = eye.add(Vec3.directionFromRotation(-up, way).scale(4.5));
		var wall = mc.level.clip(new ClipContext(eye, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, mc.player));
		return room += (Math.clamp((float) wall.getLocation().distanceTo(eye) - 0.5f, 0.6f, 4) - room) * 0.2f;
	}
	/** Every line hangs a little differently, and breathes. */
	private static void lean(PoseStack pose, float tilt, int seed) {
		double t = System.nanoTime() / 1e9;
		pose.rotate(new Quaternionf().rotationYXZ((float) (tilt * (0.16 * Math.sin(seed * 2.4) + 0.03 * Math.sin(t * 0.7))), (float) (tilt * (0.06 * Math.cos(seed * 1.7) + 0.02 * Math.sin(t * 0.5))), (float) (tilt * 0.13 * Math.sin(seed * 4.1))));
	}
	private static double card() {
		return (System.nanoTime() - song.started) / 1e6;
	}

	/** For the live pictures: a made-up song that repeats, hanging in the evening sky. */
	public static void example(PoseStack pose, SubmitNodeCollector nodes, double seconds, Object as) {
		Look look = (Look) as;
		lean(pose, look.tilt, 3);
		Ink ink = Ink.bent(new Ink.World(pose, nodes), look.bend);
		draw(i -> ink, i -> null, EXAMPLE, seconds * 1000 % TRIAL, look, 1, Double.MAX_VALUE);
	}
	public static Object look() {
		return Look.now(EXAMPLE.colors);
	}
	private static final Song EXAMPLE = new Song("Loom", "", 0, 0, false, new Cover(new byte[0], 0xFFFF8A5C, 0xFF7FB8FF));
	private static final double TRIAL = 13000;
	static {
		EXAMPLE.lines = Song.lines(List.of(300d, 3400d, 6500d, 9600d, TRIAL), List.of("Every word lights up", "the moment you hear it", "high above the quiet hills", "until the morning comes", ""), List.of(new double[0], new double[0], new double[0], new double[0], new double[0]));
	}

	/** For choosing a font by its look. */
	public static Component inFont(String text, int font) {
		return Component.literal(text).withStyle(Verse.style(font));
	}

	private static int index(List<Song.Line> lines, double at) {
		if (lines == null) return -1;
		int i = -1;
		while (i + 1 < lines.size() && lines.get(i + 1).at() <= at) i++;
		return i;
	}
	/** Everything follows from the place in the song, so skipping and pausing always look right. */
	private static void draw(Hung hung, IntFunction<Object> spots, Song song, double at, Look look, float shown, double card) {
		float alpha = shown * look.opacity;
		int now = index(song.lines, at);
		double first = Double.MAX_VALUE;
		if (song.lines != null) for (var l : song.lines) if (l.words().length > 0) {
			first = l.at();
			break;
		}
		if (card < look.card && at < first) card(hung.ink(now), song, card, look, alpha * smooth((first - at) / 400));
		if (song.lines == null || song.lines.isEmpty()) return;
		if (look.show == ROLLING) rolling(hung.ink(now), song.lines, now, at, first, look, alpha);
		else if (look.show == SCATTERED) scattered(hung, song.lines, now, at, look, alpha);
		else stacked(hung, spots, song.lines, now, at, look, alpha);
	}
	/** Gives every line its own ink, because each one may hang somewhere else. */
	private interface Hung {
		Ink ink(int line);
	}
	private static Verse verse(Song.Line l, Look look) {
		var type = look.type();
		return VERSES.computeIfAbsent(new Made(l, type), m -> new Verse(l, type));
	}

	/** The line of the moment, and the ones before that rise and fade above it. */
	private static void stacked(Hung hung, IntFunction<Object> spots, List<Song.Line> lines, int now, double at, Look look, float alpha) {
		// Newest first: how often a line was pushed, how far up, and by which line last.
		float pushed = 0, up = 0, above = 0;
		int newer = -1, count = 0;
		for (int i = now; i >= 0 && count <= look.old + 1; i--) {
			Song.Line l = lines.get(i);
			if (l.words().length == 0) continue;
			Verse v = verse(l, look);
			if (newer >= 0) {
				float moved = smooth((at - lines.get(newer).at()) / 600);
				pushed += moved;
				// Another place in the sky has room of its own.
				if (spots.apply(i) != spots.apply(newer)) up = 0;
				else up += ((above + v.height) / 2 + 5) * moved;
			}
			// Each line is pushed out by the one that comes `old` lines later.
			double gone = count == 0 ? Double.MAX_VALUE : push(lines, i, look.old + 1, now);
			float end = Math.max(smooth((at - gone) / 420), smooth((at - l.end() - look.hold) / 600)), a = alpha * (float) Math.pow(0.5, pushed) * (1 - end) * (1 - end);
			if (a >= 0.02f) {
				Ink ink = hung.ink(i);
				float size = 1 - 0.14f * Math.min(1, pushed), y = up + 9 * end, glow = look.glow * (1 - 0.8f * Math.min(1, pushed));
				for (Verse.Word w : v.words) {
					if (look.show == WORDS) word(ink, w, at, size, y, a, glow, look);
					else if (look.show == KARAOKE) sung(ink, w, at, v.words.getFirst().from(), size, y, a, glow, look);
					else {
						float in = smooth((at - l.at()) / 700 * look.speed);
						write(ink, w, w.x() * size, w.y() * size - y + 5 * (1 - in), size, 0, a * in, glow, look.edge);
					}
				}
			}
			above = v.height;
			newer = i;
			count++;
		}
	}
	/** When the n-th line with words after this one begins. */
	private static double push(List<Song.Line> lines, int from, int n, int now) {
		for (int i = from + 1; i <= now; i++) if (lines.get(i).words().length > 0 && --n == 0) return lines.get(i).at();
		return Double.MAX_VALUE;
	}
	/** Several lines below each other that move up, the one of the moment big and bright. */
	private static void rolling(Ink ink, List<Song.Line> lines, int now, double at, double first, Look look, float alpha) {
		float soon = smooth((at - first + 2500) / 600);
		if (soon == 0) return;
		List<Song.Line> all = lines.stream().filter(l -> l.words().length > 0).toList();
		int middle = 0;
		while (middle + 1 < all.size() && all.get(middle + 1).at() <= at) middle++;
		float moved = middle == 0 ? 1 : smooth((at - all.get(middle).at()) / 500), center = middle - 1 + moved;
		float back = middle == 0 ? 0 : (1 - moved) * step(all, middle - 1, look);
		for (int i = Math.max(0, middle - 3); i <= Math.min(all.size() - 1, middle + 2); i++) {
			float y = back, away = Math.abs(i - center);
			for (int k = middle; k < i; k++) y += step(all, k, look);
			for (int k = i; k < middle; k++) y -= step(all, k, look);
			float near = 1 - Math.min(1, away), a = alpha * soon * (near + (1 - near) * 0.55f) * Math.clamp(2.6f - away, 0, 1), size = 0.78f + 0.3f * near;
			for (Verse.Word w : verse(all.get(i), look).words) write(ink, w, w.x() * size, y + w.y() * size, size, 0, a, look.glow * near, look.edge);
		}
	}
	private static float step(List<Song.Line> all, int i, Look look) {
		return (verse(all.get(i), look).height + verse(all.get(i + 1), look).height) / 2 * 0.95f + 5;
	}

	/** Columns and rows that follow each other far apart. */
	private static final int[] PLACES = { 0, 4, 2, 3, 1, 5 };
	/** Every word somewhere else, in its own size and slant. A few stay for a moment. */
	private static void scattered(Hung hung, List<Song.Line> lines, int now, double at, Look look, float alpha) {
		record Piece(Verse.Word word, int line) { }
		List<Piece> words = new ArrayList<>();
		int from = now;
		while (from > 0 && words.size() < 6 && from > now - 4) {
			from--;
			words.clear();
			for (int i = from; i <= now; i++) for (var w : lines.get(i).words().length == 0 ? List.<Verse.Word>of() : verse(lines.get(i), look).words) words.add(new Piece(w, i));
		}
		if (from == now && now >= 0 && lines.get(now).words().length > 0) for (var w : verse(lines.get(now), look).words) words.add(new Piece(w, now));
		// Counted from the start of the song, so that a word keeps its place.
		int number = 0;
		for (int i = 0; i < from; i++) number += lines.get(i).words().length;
		for (int i = 0; i < words.size(); i++, number++) {
			var w = words.get(i).word;
			double until = Math.min(w.to() + Math.min(look.hold, 2500), i + 4 < words.size() ? words.get(i + 4).word.from() : Double.MAX_VALUE);
			if (at < w.from() || at > until + 300) continue;
			int cell = PLACES[number % 6];
			double chance = Math.sin(number * 12.9898) * 43758.5453, other = Math.sin(number * 78.233) * 12543.123;
			float r1 = (float) (chance - Math.floor(chance)) - 0.5f, r2 = (float) (other - Math.floor(other)) - 0.5f, off = smooth((at - until) / 300);
			float size = Math.min(1.5f + 0.9f * (r1 + 0.5f), 62 / Math.max(10, w.width())), x = (cell % 3 - 1) * 66 + r2 * 16, y = (cell / 3 * 2 - 1) * 19 + r1 * 12 - 12 * off, turn = r2 * (0.25f + 0.75f * look.tilt), a = alpha * (1 - off) * (1 - off), flash = (float) Math.exp(-(at - w.from()) / 300);
			int n = w.letters().length;
			double step = Math.min(22, (w.to() - w.from()) * 0.4 / n);
			float cos = (float) Math.cos(turn), sin = (float) Math.sin(turn);
			Ink ink = hung.ink(words.get(i).line);
			for (int c = 0; c < n; c++) {
				double k = Math.clamp((at - w.from() - step * c) / 260 * look.speed, 0, 1);
				if (k <= 0) break;
				var l = w.letters()[c];
				Way way = Way.of(look.move, k, c);
				float lx = (l.x() + way.x) * size, ly = way.y * size;
				write(ink, l, x + lx * cos - ly * sin, y + lx * sin + ly * cos, size * way.size, turn + way.turn, a * way.alpha, look.glow * (0.6f + flash), look.edge);
			}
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
	/** The whole line stands there as an outline, and color fills it exactly as far as it is sung. */
	private static void sung(Ink ink, Verse.Word w, double at, double start, float size, float up, float a, float glow, Look look) {
		float x = w.x() * size, y = w.y() * size - up, in = smooth((at - start + 80) / 260 * look.speed);
		if (at >= w.to()) {
			write(ink, w, x, y, size, 0, a, glow * 0.8f, look.edge);
			return;
		}
		if (at < w.from()) {
			hollow(ink, w, x, y, size, a * in * look.dim);
			return;
		}
		float edge = (float) ((at - w.from()) / (w.to() - w.from())) * w.width() - w.width() / 2;
		for (var l : w.letters()) {
			float full = Math.clamp((edge - l.x()) / Math.max(1, l.width()) + 0.5f, 0, 1);
			if (full < 1) hollow(ink, l, x + l.x() * size, y, size, a * (1 - full) * look.dim);
			write(ink, l, x + l.x() * size, y, size, 0, a * full, glow * full, look.edge);
		}
		float bar = x + edge * size;
		ink.light(bar, y, 12 * size, 22 * size, Math.round(a * 110) << 24 | w.color() & 0xFFFFFF, 14);
		ink.bar(bar - 0.4f * size, y - 6 * size, 0.8f * size, 12 * size, white(a));
	}
	private static void hollow(Ink ink, Verse.Piece p, float x, float y, float size, float a) {
		if (a < 0.1f) return;
		if (p instanceof Verse.Word w && (w.spaced() || ink.bends())) {
			for (var l : w.letters()) hollow(ink, l, x + l.x() * size, y, size, a);
			return;
		}
		around(ink, p, x, y, 0.55f * size, size, 0, Math.round(a * 255) << 24 | Verse.mix(p.color(), -1, 0.3f) & 0xFFFFFF, 1);
		ink.text(p.plain(), p.width(), x, y, size, 0, Math.round(Math.min(1, a * 1.3f) * 255) << 24 | 0x10131C, 0);
	}

	private static final float LONG = 250;
	/** A narrow bar: cover, the line of the moment, how loud it feels, and how far the song is. */
	private static void bar(Ink ink, Song song, double at, Look look, float alpha) {
		if (alpha < 0.02f) return;
		ink.bar(0, 0, LONG, 24, Math.round(alpha * 205) << 24 | 0x0B0D12);
		float left = 7, right = LONG - 24;
		if (song.cover != null) {
			ink.picture(song.cover, 12, 12, 17, white(alpha));
			left = 26;
		}
		int now = index(song.lines, at);
		Song.Line l = now < 0 ? null : song.lines.get(now);
		if (l == null || l.words().length == 0) {
			var name = Verse.whole(song.artist.isEmpty() ? song.title : song.title + ", " + song.artist, look.font, -1);
			float size = Math.min(1, (right - left) / Math.max(1, name.width()));
			ink.text(name.text(), name.width(), left + name.width() * size / 2, 11, size, 0, white(alpha * 0.8f), 0);
		} else {
			// One row, whatever the longest row elsewhere is.
			var t = look.type();
			var type = new Verse.Type(t.font(), t.upper(), t.first(), t.second(), t.gap(), 100_000, t.hue());
			Verse v = VERSES.computeIfAbsent(new Made(l, type), m -> new Verse(l, type));
			var end = v.words.getLast();
			float long1 = end.x() * 2 + end.width(), size = Math.min(1, (right - left) / Math.max(1, long1)), in = smooth((at - l.at() + 60) / 220);
			for (var w : v.words) {
				float lit = smooth((at - w.from()) / 160);
				write(ink, w, left + (long1 / 2 + w.x()) * size, 11 + 4 * (1 - in), size, 0, alpha * in * (0.38f + 0.62f * lit), 0, 0);
			}
		}
		double beat = song.playing || song == EXAMPLE ? at / 1000 : 0;
		for (int i = 0; i < 4; i++) {
			float h = 2 + 8 * (float) Math.abs(Math.sin(beat * (3.1 + i * 0.83) + i * 1.7));
			ink.bar(LONG - 18 + i * 3, 17 - h, 1.8f, h, white(alpha * 0.9f));
		}
		ink.bar(0, 23, LONG * song.part(at), 1, Math.round(alpha * 255) << 24 | look.first & 0xFFFFFF);
	}
	/** Cover, name and artist when a song begins. */
	private static void card(Ink ink, Song song, double t, Look look, float alpha) {
		float out = smooth((t - look.card + 350) / 350), a = alpha * (1 - out);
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
		float rest = text * k3 * (1 - (float) Math.clamp(t / look.card, 0, 1));
		if (rest > 0.5f) ink.bar(x, 15 + rise, rest, 0.8f, Math.round(a * 200) << 24 | look.second & 0xFFFFFF);
	}

	/** With light in the shape of the letters behind it, and a thin dark edge so that it can be read in front of a bright sky. */
	private static void write(Ink ink, Verse.Piece p, float x, float y, float size, float turn, float a, float glow, int edge) {
		if (a < 0.02f) return;
		if (p instanceof Verse.Word w && (w.spaced() || ink.bends())) {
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
		float thick = (edge >>> 24) / 255f;
		int dark = Math.round(a * a * thick * (1 - 0.6f * Math.min(1, glow) * (1 - thick)) * 255);
		if (dark > 25) around(ink, p, x, y + 0.25f * size, (0.4f + 0.8f * thick) * size, size, turn, dark << 24 | edge & 0xFFFFFF, 1);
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
