package loom.client.ui;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import loom.client.Game;
import loom.client.Option;
import loom.client.Options;
import loom.client.hud.Hud;
import loom.client.hud.HudPart;
import loom.client.items.Food;
import loom.client.look.Beam;
import loom.client.look.Look;
import loom.client.lyrics.Lyrics;
import loom.client.look.Motion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.core.ClientAsset;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Shows right in the menu what a setting does, with the values it has at that moment. */
final class Preview {
	private interface Scene {
		void draw(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small);
	}
	private static final Map<String, Scene> ALL = new LinkedHashMap<>();
	private static final int NIGHT = 0xFF0B1020, NIGHT_LOW = 0xFF1C2742, DAY = 0xFF6E9BD1, DAY_LOW = 0xFFBFD6EC, DUSK = 0xFF3B3A66, DUSK_LOW = 0xFFE59A6C;
	private static final Option MOTION = Options.get("menu.motion");

	static {
		ALL.put("zoom", Preview::zoom);
		ALL.put("motion", Preview::motion);
		ALL.put("bright", Preview::bright);
		ALL.put("fire", Preview::fire);
		ALL.put("shield", Preview::shield);
		ALL.put("fog", Preview::fog);
		ALL.put("outline", Preview::outline);
		ALL.put("loot", Preview::loot);
		ALL.put("lyrics", Preview::lyrics);
		ALL.put("cape", Preview::cape);
		ALL.put("tag", (ui, slot, x, y, w, h, time, small) -> named(ui, slot, x, y, w, h, Component.literal(Minecraft.getInstance().getUser().getName())));
		ALL.put("time", Preview::time);
		ALL.put("crosshair", (ui, slot, x, y, w, h, time, small) -> {
			meadow(ui, slot, x, y, w, h, List.of());
			ui.crosshair(x + w / 2, y + h / 2);
		});
		ALL.put("hitbox", Preview::hitbox);
		ALL.put("hit", Preview::hit);
		ALL.put("shieldfix", Preview::shields);
		ALL.put("freelook", Preview::freelook);
		ALL.put("tiers", (ui, slot, x, y, w, h, time, small) -> named(ui, slot, x, y, w, h, Component.literal("HT3 ").withColor(0xFFD479).append(Component.literal("Mira").withColor(0xFFFFFF))));
		for (String id : new String[] { "me", "words", "hide", "stack", "times", "heads" }) ALL.put(id, Preview::chat);
		ALL.put("food", Preview::food);
		ALL.put("shulker", Preview::shulker);
		ALL.put("lock", Preview::lock);
		ALL.put("points", Preview::points);
		for (HudPart p : Hud.PARTS) ALL.putIfAbsent(p.option.id, (ui, slot, x, y, w, h, time, small) -> part(ui, p, slot, x, y, w, h));
	}

	private Preview() { }

	static boolean has(Option o) {
		return ALL.containsKey(o.id);
	}
	/** Draws the feature as if it were on. A small one stands still. */
	static void draw(Ui ui, Option feature, Object slot, float x, float y, float w, float h, boolean small) {
		// Thirty steps a second are smooth enough for a picture this size.
		float time = small || !MOTION.active() ? 0.5f : System.nanoTime() / 33_333_333L % 1_080_000 / 30f;
		ui.clip(x, y, w, h);
		Options.as(Map.of(feature, 1.0), () -> ALL.get(feature.id).draw(ui, slot, x, y, w, h, time, small));
		ui.unclip();
	}
	/** The whole screen of a setup, with its parts bigger than they are. */
	static void setup(Ui ui, Object slot, float x, float y, float w, float h) {
		ui.clip(x, y, w, h);
		meadow(ui, slot, x, y, w, h, List.of());
		ui.fill(x, y, w, h, 0x38050608);
		float wide = 1560, high = wide * h / w, k = w / wide;
		for (HudPart p : Hud.PARTS) if (p.active()) {
			float pw = p.width(true) * p.scale(), ph = p.height(true) * p.scale();
			float[] at = p.place();
			// The hotbar is not in the picture, so what stands beside it moves in.
			float dx = at[0] == 0.5f ? Math.clamp(at[2], -300, 300) : at[2];
			p.paint(ui, x + k * Math.clamp(at[0] * (wide - pw) + dx, 0, wide - pw), y + k * Math.clamp(at[1] * (high - ph) + at[3], 0, high - ph), k * p.scale(), true);
		}
		if (Options.get("points").active()) {
			mark(ui, x + w * 0.58f, y + h * 0.34f, "Base", "214 m", 0xFFFFFFFF);
			mark(ui, x + w * 0.3f, y + h * 0.5f, "Last death", "61 m", 0xFFFF7A7A);
		}
		if (Options.get("crosshair").active()) ui.crosshair(x + w / 2, y + h / 2);
		ui.unclip();
	}

	private static float blend(float a, float b, float t) {
		return a + (b - a) * Math.clamp(t, 0, 1);
	}
	private static int mix(int a, int b, float t) {
		int out = 0;
		for (int s = 0; s < 32; s += 8) out |= Math.round(blend(a >>> s & 255, b >>> s & 255, t)) << s;
		return out;
	}
	private static void sky(Ui ui, float x, float y, float w, float h) {
		ui.gradient(x, y, w, h, DAY, DAY_LOW);
	}
	private static Object key(Object... parts) {
		return List.of(parts);
	}
	private static void meadow(Ui ui, Object slot, float x, float y, float w, float h, List<Stage.Piece> more) {
		sky(ui, x, y, w, h);
		var s = new Stage(more.isEmpty() ? "meadow" : null, new Vec3(0, 2.2, -5), new Vec3(0, 1.9, 6), 42).add(Props.meadow());
		more.forEach(s::add);
		ui.stage(s, slot, x, y, w, h);
	}

	private static void hitbox(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		sky(ui, x, y, w, h);
		boolean reach = Options.get("hitbox.reach").active(), corners = Options.get("hitbox.shape").get() == 1;
		int usual = (int) (long) Options.get("hitbox.color").get(), near = reach ? (int) (long) Options.get("hitbox.near").get() : usual;
		float width = Options.get("hitbox.width").number(), fill = Options.get("hitbox.fill").number() / 100;
		// The one in front comes into reach and leaves it again.
		float step = small ? 0 : 0.5f + 0.5f * (float) Math.sin(time * 1.1f), swing = small ? 0.25f : time * 1.4f % 2;
		double ax = small ? 0.75 : 1.3, az = 1.1 + 1.5 * step, bx = small ? -0.95 : -1.5, bz = 3.4;
		var s = new Stage(key("hitbox", usual, near, corners, width, fill, time, Options.get("hitbox.on").options.stream().map(Option::get).toList()), new Vec3(0, 1.4, -4), new Vec3(0, 0.98, 1.4), 27).add(Props.meadow());
		var walk = new Props.Pose(time * 20, time * 7, small ? 0.5f : 0.25f, 0);
		s.add(Props.person(Props.skin(9), ax, az, 125, new Props.Pose(time * 20, time * 5, 0.35f, swing < 1 ? swing : 0), Items.DIAMOND_SWORD, false, true, false));
		s.add(Props.person(Props.skin(15), bx, bz, -140, walk, Items.NETHERITE_AXE, true, true, false));
		if (Options.get("hitbox.on.players").active()) {
			cage(s, ax, az, 0.74, 1.98, width, corners, fill, step < 0.62f ? near : usual);
			cage(s, bx, bz, 0.74, 1.98, width, corners, fill, usual);
		}
		if (!small) {
			s.add(Props.sheep(3.9, 2.6, 150)).add(Props.zombie(-4.3, 3.2, -160, walk)).add(Props.thing(Props.stack(Items.EMERALD), -2.9, 0.25, 1.2, time * 60, 1));
			if (Options.get("hitbox.on.animals").active()) cage(s, 3.9, 2.6, 0.9, 1.3, width, corners, fill, usual);
			if (Options.get("hitbox.on.monsters").active()) cage(s, -4.3, 3.2, 0.6, 1.95, width, corners, fill, usual);
			if (Options.get("hitbox.on.items").active()) cage(s, -2.9, 1.2, 0.25, 0.25, width, corners, fill, usual);
		}
		ui.stage(s, slot, x, y, w, h);
	}
	private static void cage(Stage s, double x, double z, double w, double h, float width, boolean corners, float fill, int color) {
		double r = w / 2;
		if (fill > 0) s.add(Props.box(x - r, 0, z - r, x + r, h, z + r, Ui.alpha(color, fill)));
		s.add(Props.edges(x - r, 0.01, z - r, x + r, h, z + r, 0.0045 * width, corners, color));
	}
	private static void hit(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		sky(ui, x, y, w, h);
		float swing = time * 1.2f % 1.4f;
		boolean hurt = swing > 0.35f && swing < 0.95f;
		var s = new Stage(key("hit", time), new Vec3(0, 1.4, -4), new Vec3(0, 0.98, 1.4), 27).add(Props.meadow());
		s.add(Props.person(Props.skin(9), 0.9, 1.3, 85, new Props.Pose(time * 20, 1, 0.3f, swing < 1 ? swing : 0), Items.DIAMOND_SWORD, false, true, false));
		s.add(Props.person(Props.skin(15), -0.7 - (hurt ? 0.12 : 0), 1.3, -95, new Props.Pose(time * 20, 2, hurt ? 0.7f : 0.2f, 0), Items.NETHERITE_AXE, true, false, hurt));
		ui.stage(s, slot, x, y, w, h);
	}
	/** The same player twice, shortly after the shield goes up and when it blocks. */
	private static void shields(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		sky(ui, x, y, w, h);
		boolean wait = on("shieldfix.wait");
		double apart = small ? 0.85 : 1.5;
		var still = new Props.Pose(time * 20, 0.6f, 0.2f, 0);
		ui.stage(new Stage(key("shields", wait, time), new Vec3(0, 1.45, -4), new Vec3(0, 1.05, 1.4), 30).add(Props.meadow())
			.add(Props.guard(Props.skin(9), apart, 1.4, 180, still, !wait)).add(Props.guard(Props.skin(9), -apart, 1.4, 180, still, true)), slot, x, y, w, h);
		if (small) return;
		float step = h * 0.62f;
		label(ui, "0.1 s", x + w / 2 - step, y + h - 24);
		label(ui, "0.3 s, it blocks", x + w / 2 + step, y + h - 24);
	}
	private static void label(Ui ui, String text, float x, float y) {
		float w = ui.width(text, 2);
		ui.box(x - w / 2 - 10, y - 14, w + 20, 28, 0xB0090A0C);
		ui.middle(text, x, y, 2, Ui.WHITE);
	}
	private static void named(Ui ui, Object slot, float x, float y, float w, float h, Component name) {
		sky(ui, x, y, w, h);
		ui.stage(new Stage(key("named", name.getString(), Props.me()), new Vec3(0, 1.5, -3.6), new Vec3(0, 1.28, 1), 32).add(Props.meadow()).add(Props.person(Props.me(), 0, 1, 165, Props.Pose.STILL, null, false, false, false)), slot, x, y, w, h);
		float wide = ui.width(name, 3), top = y + h * 0.09f;
		ui.fill(x + w / 2 - wide / 2 - 8, top - 15, wide + 16, 30, 0x66000000);
		ui.line(name, x + w / 2 - wide / 2, top, 3, Ui.WHITE);
	}
	private static void freelook(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		sky(ui, x, y, w, h);
		double a = Math.sin(time * 0.8) * 0.9;
		ui.stage(new Stage(key("freelook", time), new Vec3(Math.sin(a) * 4.2, 2.1, 2 - Math.cos(a) * 4.2), new Vec3(0, 1.3, 2), 38).add(Props.meadow()).add(Props.person(Props.me(), 0, 2, 0, new Props.Pose(time * 20, time * 12, 0.8f, 0), Items.NETHERITE_SWORD, true, false, false)), slot, x, y, w, h);
	}
	private static void cape(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		sky(ui, x, y, w, h);
		float strength = Options.get("cape.strength").number();
		ui.stage(new Stage(key("cape", strength, time), new Vec3(-2.1, 1.6, -2.3), new Vec3(0, 0.98, 1), 32).add(Props.meadow()).add(Props.person(caped(), 0, 1, 0, new Props.Pose(time * 20, time * 13, 0.9f, 0), null, false, false, false)), slot, x, y, w, h);
	}
	private static Identifier cloth;
	/** The own skin. Who has no cape sees one of Loom. */
	private static PlayerSkin caped() {
		PlayerSkin me = Props.me();
		if (me.cape() != null) return me;
		if (cloth == null) {
			var picture = new NativeImage(64, 32, false);
			for (int i = 0; i < 64; i++) for (int j = 0; j < 32; j++) {
				boolean edge = i == 1 || i == 10 || j == 1 || j == 16, letter = i == 4 && j > 4 && j < 13 || j == 12 && i > 3 && i < 9;
				picture.setPixel(i, j, letter ? 0xFFF4F4F6 : edge ? 0xFF3A3D45 : 0xFF17181C);
			}
			cloth = Identifier.fromNamespaceAndPath("loom", "cape");
			Game.picture(cloth, picture);
		}
		return PlayerSkin.insecure(me.body(), new ClientAsset.DownloadedTexture(cloth, ""), null, me.model());
	}

	private static void zoom(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		sky(ui, x, y, w, h);
		float level = Options.get("zoom.level").number(), slow = Math.max(0.02f, Options.get("zoom.time").number()), t = time % 4;
		// Two seconds near, two seconds far, with the speed the player chose.
		float near = t < 2 ? 1 - (float) Math.exp(-t * 5 / slow) : (float) Math.exp(-(t - 2) * 5 / slow);
		float fov = 46 / blend(1, level, small ? 1 : near);
		ui.stage(new Stage(key("zoom", Math.round(fov * 20)), new Vec3(0, 2, -5), new Vec3(1.5, 1.2, 9.5), fov).add(Props.meadow()).add(Props.person(Props.skin(9), 1.5, 9.5, 160, Props.Pose.STILL, Items.DIAMOND_SWORD, false, true, false)), slot, x, y, w, h);
	}
	private static void motion(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		sky(ui, x, y, w, h);
		int kind = (int) Options.get("motion.type").get();
		// Natural only smears what the camera passes, so the fighter in front stays sharp.
		boolean sharp = kind == Motion.NATURAL;
		// The same pictures the blur would mix, newest last. Evenly for a shutter, less the older they are for a trail.
		int n = kind == Motion.FRAMES ? 5 : small ? 6 : 8;
		float trail = Options.get("motion.strength").number() / 100 * (kind >= Motion.TRAIL ? 0.24f : 0.13f);
		for (int i = n - 1; i >= 0; i--) {
			float t = time - trail * i / n;
			var s = swing(t, key("motion", kind, trail, i, time)).add(Props.meadow());
			if (!sharp) s.add(fighter(t));
			s.weight = kind >= Motion.TRAIL ? i == n - 1 ? 1 : kind == Motion.GLOW ? 0.38f : 0.3f : 1f / (n - i);
			ui.stage(s, slot + "-" + i, x, y, w, h);
		}
		if (sharp) ui.stage(swing(time, key("fighter", time)).add(fighter(time)), slot + "-front", x, y, w, h);
	}
	private static Stage swing(float t, Object key) {
		float turn = (float) Math.sin(t * 1.9f) * 0.55f;
		return new Stage(key, new Vec3(turn * 1.5, 1.6, -3.6), new Vec3(turn * 5.5, 1.2, 4), 34);
	}
	private static Stage.Piece fighter(float t) {
		return Props.person(Props.skin(9), 0.6, 2, 150, new Props.Pose(t * 20, t * 12, 0.8f, Math.max(0.01f, t * 1.6f % 1)), Items.DIAMOND_SWORD, false, true, false);
	}
	private static void bright(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		ui.gradient(x, y, w, h, NIGHT, NIGHT_LOW);
		ui.stage(new Stage("bright", new Vec3(0, 2.2, -5), new Vec3(0, 1.9, 6), 42).add(Props.meadow(NIGHT_LOW)).add(Props.zombie(1.6, 3, -170, Props.Pose.STILL)), slot, x, y, w, h);
		float dark = 0.82f * (1 - Options.get("bright.level").number() / 100);
		// Without it on the left, with it on the right.
		ui.fill(x, y, w / 2, h, Ui.alpha(0xFF05070D, 0.82f));
		ui.fill(x + w / 2, y, w / 2, h, Ui.alpha(0xFF05070D, dark));
		halves(ui, x, y, w, h);
	}
	private static void halves(Ui ui, float x, float y, float w, float h) {
		ui.fill(x + w / 2 - 1, y, 2, h, Ui.WHITE);
		ui.text("Off", x + 16, y + h - 20, 2, Ui.WHITE);
		ui.right("On", x + w - 16, y + h - 20, 2, Ui.WHITE);
	}
	private static void fog(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		boolean clear = Options.get("fog.land").active();
		sky(ui, x, y, w, h);
		var s = new Stage(key("fog", clear), new Vec3(0, 2.2, -5), new Vec3(0, 1.9, 6), 42).add(Props.meadow());
		if (!clear) for (int z = 20; z > 4; z -= 2) s.add(Props.box(-40, -2, z, 40, 24, z + 0.01, Ui.alpha(DAY_LOW, 0.16f)));
		ui.stage(s, slot, x, y, w, h);
		if (Options.get("fog.pumpkin").active()) return;
		ui.alpha *= 0.85f;
		ui.picture(Identifier.withDefaultNamespace("textures/misc/pumpkinblur.png"), x, y, w, h);
		ui.alpha /= 0.85f;
	}
	private static void fire(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		meadow(ui, slot, x, y, w, h, List.of());
		float size = h * 1.25f, top = y + h * (0.64f - 0.72f * Options.get("fire.height").number() / 100);
		var flame = Props.block("fire_1");
		for (int i = -2; i < 2; i++) ui.flame(flame, x + w / 2 + i * size * 0.92f, top, size);
	}
	private static void shield(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		meadow(ui, slot, x, y, w, h, List.of());
		float down = (Options.get("shield.height").number() / 100 - 1) * 0.6f;
		ItemStack shield = Props.stack(Items.SHIELD);
		ui.stage(new Stage(key("shield", down, shield.isEmpty()), Vec3.ZERO, new Vec3(0, 0, -1), 46).add(Props.thing(shield, ItemDisplayContext.FIRST_PERSON_LEFT_HAND, -0.62, -0.02 + down * 0.8, -1.25, 0, 1)), slot + "-hand", x, y, w, h);
	}
	private static void outline(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		sky(ui, x, y, w, h);
		int color = (int) (long) Options.get("outline.color").get();
		float width = Options.get("outline.width").number(), fill = Options.get("outline.fill").number() / 100;
		var block = new Props.Blocks().put(0, 0, 0, Props.Blocks.PLANKS).put(-2, 0, 1, Props.Blocks.LOG).put(2, 0, 1, Props.Blocks.DEEP).put(2, 1, 1, Props.Blocks.DEEP);
		var s = new Stage(key("outline", color, width, fill), new Vec3(1.9, 2.1, -3.2), new Vec3(0.5, 0.55, 0.5), 32).add(Props.meadow()).add(block);
		if (fill > 0) s.add(Props.box(-0.003, 0, -0.003, 1.003, 1.003, 1.003, Ui.alpha(color, fill)));
		ui.stage(s.add(Props.edges(0, 0, 0, 1, 1, 1, 0.0032 * width, false, color)), slot, x, y, w, h);
	}
	private static void loot(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		ui.gradient(x, y, w, h, DUSK, DUSK_LOW);
		Beam beam = Beam.now();
		int mine = Options.get("loot.mine").color(0), count = 3;
		List<ItemStack> own = ItemsScreen.first(Options.get("loot.list"), 1);
		// Something of the player's own stands there as soon as it can glow.
		if (!own.isEmpty() || Options.get("loot.from").get() == 3) count = 4;
		ItemStack[] things = { Props.stack(Items.EXPERIENCE_BOTTLE), Props.stack(Items.GOLDEN_APPLE), Props.stack(Items.ELYTRA), own.isEmpty() ? Props.stack(Items.DIAMOND) : own.getFirst() };
		int[] colors = { Look.loot(1), Look.loot(2), Look.loot(3), mine };
		var s = new Stage(key("loot", beam, List.of(colors[0], colors[1], colors[2], colors[3]), count, things[3].getItem(), time), new Vec3(0, 2.1, -4.6), new Vec3(0, 1.5, 3), 38).add(Props.meadow(DUSK_LOW));
		for (int i = 0; i < count; i++) {
			double at = (i - (count - 1) / 2.0) * (small ? 1.1 : 1.9), deep = 1 + i % 2;
			int color = colors[i];
			s.add(Props.thing(things[i], at, 0.2 + 0.06 * Math.sin(time * 2 + i), deep, time * 50 + i * 70, 1.5f));
			if (color != 0) s.add((pose, nodes, camera) -> {
				pose.translate(at, 0.1, deep);
				beam.submit(pose, nodes, time * 20, color);
			});
		}
		ui.stage(s, slot, x, y, w, h);
	}
	private static void lyrics(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		ui.gradient(x, y, w, h, NIGHT, DUSK);
		Object look = Lyrics.look();
		// The small ones stand still at a moment that shows their kind.
		double at = small ? 1.9 : time;
		if (!small && Lyrics.flat()) {
			Hud.PARTS.stream().filter(p -> p.option.id.equals("lyrics")).forEach(p -> part(ui, p, slot, x, y, w, h));
			return;
		}
		// Small ones show nothing but the letters, scattered ones need more room.
		float size = !small ? 0.13f : Options.get("lyrics.show").get() == 2 ? 0.06f : 0.09f;
		var stage = new Stage(key("lyrics", look, at), new Vec3(0, 2.2, -5), new Vec3(0, 3.4, 6), 40);
		if (!small) stage.add(Props.meadow(NIGHT_LOW));
		ui.stage(stage.add((pose, nodes, camera) -> {
			pose.translate(0, small ? 3.2 : 4.2, 4);
			pose.rotate(new org.joml.Quaternionf().rotationY((float) Math.PI));
			pose.scale(size, -size, size);
			Lyrics.example(pose, nodes, at, look);
		}), slot, x, y, w, h);
	}
	private static void time(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		float hour = Options.get("time.hour").number(), sun = (float) -Math.cos(hour / 24 * 2 * Math.PI), light = Math.clamp(sun * 2.5f + 0.35f, 0, 1), dusk = Math.max(0, 1 - Math.abs(sun) * 3.2f);
		ui.gradient(x, y, w, h, mix(mix(NIGHT, DAY, light), DUSK, dusk), mix(mix(NIGHT_LOW, DAY_LOW, light), DUSK_LOW, dusk));
		// The sun rises on the left at six, the moon twelve hours later.
		for (int i = 0; i < 2; i++) {
			double a = (hour - 6 + 12 * i) / 12 * Math.PI;
			float sx = x + w / 2 - (float) Math.cos(a) * w * 0.4f, sy = y + h * 0.72f - (float) Math.sin(a) * h * 0.6f;
			ui.fill(sx - 18, sy - 18, 36, 36, i == 0 ? 0xFFFFF3C4 : 0xFFDDE3EE);
		}
		ui.stage(new Stage(key("time", hour), new Vec3(0, 2.2, -5), new Vec3(0, 2.9, 6), 46).add(Props.meadow(mix(mix(NIGHT_LOW, DAY_LOW, light), DUSK_LOW, dusk))), slot, x, y, w, h);
		ui.fill(x, y, w, h, Ui.alpha(0xFF070B18, 0.62f * (1 - light)));
		ui.fill(x, y, w, h, Ui.alpha(0xFFE07B3C, 0.05f * dusk));
	}

	private static void part(Ui ui, HudPart p, Object slot, float x, float y, float w, float h) {
		meadow(ui, slot, x, y, w, h, List.of());
		ui.fill(x, y, w, h, 0x30050608);
		float pw = p.width(true), ph = p.height(true), k = Math.min(1.15f, Math.min((w - 24) / pw, (h - 20) / ph));
		p.paint(ui, x + (w - pw * k) / 2, y + (h - ph * k) / 2, k, true);
	}
	private static void mark(Ui ui, float x, float y, String name, String far, int color) {
		for (float i = -7; i < 7; i++) ui.fill(x - 7 + Math.abs(i), y - 20 + i, 2 * (7 - Math.abs(i)), 1.4f, color);
		ui.middle(name, x, y + 4, 2, Ui.WHITE);
		if (Options.get("points.far").active()) ui.middle(far, x, y + 26, 2, Ui.GREY);
	}
	private static void points(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		meadow(ui, slot, x, y, w, h, List.of());
		mark(ui, x + w * 0.62f, y + h * 0.36f, "Base", "214 m", Rows.COLORS[6]);
		mark(ui, x + w * 0.24f, y + h * 0.5f, "Village", "88 m", Rows.COLORS[1]);
		if (Options.get("points.death").active()) mark(ui, x + w * 0.43f, y + h * 0.6f, "Last death", "31 m", Rows.COLORS[3]);
	}

	private static void chat(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		meadow(ui, slot, x, y, w, h, List.of());
		String me = Minecraft.getInstance().getUser().getName();
		Style mine = on("me") ? Style.EMPTY.withColor((int) (long) Options.get("me.color").get() & 0xFFFFFF).withBold(on("me.bold")) : Style.EMPTY;
		List<String> words = Options.get("words.list").parts(), gone = Options.get("hide.list").parts();
		String word = words.isEmpty() ? "mace" : words.getFirst();
		Style marked = on("words") ? Style.EMPTY.withColor((int) (long) Options.get("words.color").get() & 0xFFFFFF) : Style.EMPTY;
		record Line(int face, String who, Component text) { }
		List<Line> lines = new ArrayList<>();
		lines.add(new Line(9, "Mira", Component.literal("anyone pvp?" ).append(on("stack") ? Component.literal(" (2)").withColor(0x8A8B8E) : Component.empty())));
		if (!on("stack")) lines.add(new Line(9, "Mira", Component.literal("anyone pvp?")));
		lines.add(new Line(15, "Tom", Component.empty().append(Component.literal((on("me") && on("me.at") ? "@" : "") + me).withStyle(mine)).append(" come to spawn")));
		lines.add(new Line(9, "Mira", Component.literal("selling ").append(Component.literal(word).withStyle(marked)).append(" for 20 diamonds")));
		if (!on("hide")) lines.add(new Line(4, "Shop", Component.literal((gone.isEmpty() ? "buy now" : gone.getFirst()) + "! best prices")));
		float line = 34, top = y + (h - lines.size() * line) / 2, left = x + 28;
		ui.fill(x, top - 8, Math.min(w, 760), lines.size() * line + 16, 0x80000000);
		for (Line l : lines) {
			float at = left;
			if (on("times")) {
				String t = on("times.seconds") ? "18:42:07 " : "18:42 ";
				ui.text(t, at, top + line / 2, 3, 0xFF8A8B8E);
				at += ui.width(t, 3);
			}
			if (on("heads")) {
				ui.gameBox(at, top + line / 2 - 12, 24);
				PlayerFaceExtractor.extractRenderState(ui.g, Props.skin(l.face), 0, 0, 16);
				ui.unbox();
				at += 34;
			}
			var all = Component.literal("<" + l.who + "> ").append(l.text);
			ui.line(all, at, top + line / 2, 3, Ui.WHITE);
			top += line;
		}
	}
	private static boolean on(String id) {
		return Options.get(id).active();
	}

	private static void food(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		meadow(ui, slot, x, y, w, h, List.of());
		// Minecraft's own pixels. The bar is 81 wide and has to fit in.
		float pixel = Math.min(5, (w - 16) / 81);
		ui.gameBox(x + (w - 81 * pixel) / 2, y + h / 2 - 3 * pixel, 16 * pixel);
		for (int i = 0; i < 10; i++) {
			Game.sprite(ui.g, Identifier.withDefaultNamespace("hud/food_empty"), i * 8, 0, 9);
			if (i > 3) Game.sprite(ui.g, Identifier.withDefaultNamespace("hud/food_full"), i * 8, 0, 9);
		}
		Food.draw(ui.g, 0, 81, 10, 12, 7, 6, 7);
		ui.unbox();
	}
	private static void shulker(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		meadow(ui, slot, x, y, w, h, List.of());
		float cell = Math.min(46, (h - 40) / 3), left = x + (w - 9 * cell) / 2, top = y + (h - 3 * cell) / 2;
		ui.box(left - 8, top - 8, 9 * cell + 16, 3 * cell + 16, on("shulker.color") ? 0xFF3F8FB3 : 0xFF2A2B30);
		ItemStack[] in = { Props.stack(Items.TOTEM_OF_UNDYING), Props.stack(Items.GOLDEN_APPLE), Props.stack(Items.ENDER_PEARL), Props.stack(Items.EXPERIENCE_BOTTLE), Props.stack(Items.END_CRYSTAL), Props.stack(Items.OBSIDIAN) };
		for (int i = 0; i < 27; i++) {
			float cx = left + i % 9 * cell, cy = top + i / 9 * cell;
			ui.fill(cx + 2, cy + 2, cell - 4, cell - 4, 0x66000000);
			if (i < 20) thing(ui, in[i * i % 6], cx + 5, cy + 5, cell - 10);
		}
	}
	private static void lock(Ui ui, Object slot, float x, float y, float w, float h, float time, boolean small) {
		meadow(ui, slot, x, y, w, h, List.of());
		float cell = 72, left = x + w / 2 - 4.5f * cell, top = y + (h - cell) / 2;
		ui.box(left - 8, top - 8, 9 * cell + 16, cell + 16, 0xE0222327);
		ItemStack[] in = { Props.stack(Items.NETHERITE_SWORD), Props.stack(Items.MACE), Props.stack(Items.ENDER_PEARL), Props.stack(Items.GOLDEN_APPLE), ItemStack.EMPTY, Props.stack(Items.SHIELD), ItemStack.EMPTY, Props.stack(Items.TOTEM_OF_UNDYING), ItemStack.EMPTY };
		for (int i = 0; i < 9; i++) {
			float cx = left + i * cell;
			ui.fill(cx + 3, top + 3, cell - 6, cell - 6, 0x66000000);
			thing(ui, in[i], cx + 10, top + 10, cell - 20);
			if (i == 0 || i == 1 || i == 7) lockSign(ui, cx + cell - 26, top + 6);
		}
	}
	private static void lockSign(Ui ui, float x, float y) {
		ui.fill(x, y, 21, 24, 0xD0090A0C);
		ui.fill(x + 6, y + 3, 9, 3, Ui.WHITE);
		ui.fill(x + 6, y + 6, 3, 6, Ui.WHITE);
		ui.fill(x + 12, y + 6, 3, 6, Ui.WHITE);
		ui.fill(x + 3, y + 12, 15, 9, Ui.WHITE);
	}
	private static void thing(Ui ui, ItemStack stack, float x, float y, float size) {
		if (stack.isEmpty()) return;
		ui.gameBox(x, y, size);
		ui.g.fakeItem(stack, 0, 0);
		ui.unbox();
	}
}
