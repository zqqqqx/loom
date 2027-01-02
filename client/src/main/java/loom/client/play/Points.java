package loom.client.play;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import loom.client.Loom;
import loom.client.Option;
import loom.client.Options;
import loom.client.WorldData;
import loom.client.ui.PointsScreen;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Marked places. Drawn flat over the world, so they cost next to nothing. */
public final class Points {
	public static final String DEATH = "Last death";
	public static final class Point {
		public String name, world;
		public int x, y, z, color;
		public boolean shown = true;
		/** The distance as text, made again when it changes. */
		private int far = -1;
		private String text = "";

		public boolean here() {
			return world.equals(world());
		}
		public int distance() {
			var p = Minecraft.getInstance().player;
			double dx = x + 0.5 - p.getX(), dy = y - p.getY(), dz = z + 0.5 - p.getZ();
			return (int) Math.sqrt(dx * dx + dy * dy + dz * dz);
		}
		public String far() {
			int d = distance();
			if (d != far) {
				far = d;
				text = d < 10_000 ? d + " m" : d / 1000 + " km";
			}
			return text;
		}
	}
	private static final Option ON = Options.get("points"), KEY = Options.get("points.key"), DIED = Options.get("points.death"), FAR = Options.get("points.far"), REACH = Options.get("points.reach");
	private static List<Point> points = new ArrayList<>();
	private static int version = -1;
	private static boolean dead;
	private static final Matrix4f VIEW = new Matrix4f();
	private static final Vector4f AT = new Vector4f();

	private Points() { }

	static String world() {
		return Minecraft.getInstance().level.dimension().identifier().toString();
	}
	public static List<Point> all() {
		var data = WorldData.now();
		if (version == WorldData.version) return points;
		version = WorldData.version;
		points = new ArrayList<>();
		if (data.has("points")) {
			try {
				for (var e : data.getAsJsonArray("points")) {
					Point p = Loom.GSON.fromJson(e, Point.class);
					if (p.name != null && p.world != null) points.add(p);
				}
			} catch (RuntimeException e) {
				Loom.LOG.warn("Could not read the waypoints: {}", e.toString());
			}
		}
		return points;
	}
	public static void save() {
		var list = new JsonArray();
		for (Point p : all()) {
			var o = new JsonObject();
			o.addProperty("name", p.name);
			o.addProperty("world", p.world);
			o.addProperty("x", p.x);
			o.addProperty("y", p.y);
			o.addProperty("z", p.z);
			o.addProperty("color", p.color);
			o.addProperty("shown", p.shown);
			list.add(o);
		}
		WorldData.now().add("points", list);
		WorldData.save();
	}
	public static Point add(String name, int color) {
		var p = new Point();
		var at = Minecraft.getInstance().player.blockPosition();
		p.name = name;
		p.world = world();
		p.x = at.getX();
		p.y = at.getY();
		p.z = at.getZ();
		p.color = color;
		all().add(p);
		save();
		return p;
	}

	public static boolean press(int code) {
		var mc = Minecraft.getInstance();
		if (!ON.active() || code != (int) KEY.get() || mc.player == null) return false;
		int n = 1;
		while (true) {
			String name = "Point " + n++;
			if (all().stream().noneMatch(p -> p.name.equals(name))) {
				mc.gui.setScreen(new PointsScreen(null, add(name, 0xFF8FB8FF)));
				return true;
			}
		}
	}
	/** Notices a death. Only the last one is kept. */
	public static void watch(LocalPlayer player) {
		boolean now = player.isDeadOrDying();
		if (now && !dead && ON.active() && DIED.active()) {
			all().removeIf(p -> p.name.equals(DEATH));
			add(DEATH, 0xFFFF7A7A);
		}
		dead = now;
	}

	public static void draw(Ui ui) {
		if (!ON.active() || all().isEmpty()) return;
		var mc = Minecraft.getInstance();
		var camera = mc.gameRenderer.mainCamera();
		var eye = camera.position();
		camera.getViewRotationProjectionMatrix(VIEW);
		String world = world();
		for (Point p : points) {
			if (!p.shown || !p.world.equals(world)) continue;
			if (REACH.get() > 0 && p.distance() > REACH.get()) continue;
			AT.set((float) (p.x + 0.5 - eye.x), (float) (p.y + 1.2 - eye.y), (float) (p.z + 0.5 - eye.z), 1);
			VIEW.transform(AT);
			if (AT.w <= 0.05f) continue;
			float x = (AT.x / AT.w + 1) / 2 * ui.w, y = (1 - AT.y / AT.w) / 2 * ui.h;
			if (x < -60 || x > ui.w + 60 || y < -60 || y > ui.h + 60) continue;
			float dx = x - ui.w / 2, dy = y - ui.h / 2;
			// The name shows up when the player looks there.
			float near = ui.move(p, dx * dx + dy * dy < 90 * 90 ? 1 : 0, 0.12f);
			mark(ui, x, y, 8 + 3 * near, p.color);
			if (FAR.active()) ui.middle(p.far(), x, y + 28, 2, Ui.alpha(Ui.WHITE, 0.65f + 0.35f * near));
			if (near > 0) {
				float w = ui.width(p.name, 3);
				ui.box(x - w / 2 - 12, y - 58, w + 24, 36, Ui.alpha(0xFF090A0C, 0.6f * near));
				ui.middle(p.name, x, y - 40, 3, Ui.alpha(Ui.WHITE, near));
			}
		}
	}
	/** A small diamond with a dark edge, readable on snow and in caves. */
	private static void mark(Ui ui, float x, float y, float size, int color) {
		for (int step = 0; step < 2; step++) {
			float r = step == 0 ? size + 3 : size;
			int c = step == 0 ? 0xA0090A0C : color;
			for (float i = -r; i < r; i += 2) ui.fill(x - (r - Math.abs(i + 1)), y + i, 2 * (r - Math.abs(i + 1)), 2, c);
		}
	}
}
