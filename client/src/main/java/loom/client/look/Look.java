package loom.client.look;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import loom.client.Option;
import loom.client.Options;
import loom.client.mixin.OverlayAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** How the world looks: color of hits, hitboxes, the outline of blocks, light on loot, time and weather. */
public final class Look {
	private static final Option HIT = Options.get("hit"), HIT_COLOR = Options.get("hit.color"), HIT_STRENGTH = Options.get("hit.strength");
	private static final Option BOX = Options.get("hitbox"), BOX_COLOR = Options.get("hitbox.color"), BOX_WIDTH = Options.get("hitbox.width"), BOX_NEAR = Options.get("hitbox.near"), BOX_REACH = Options.get("hitbox.reach"), BOX_SHAPE = Options.get("hitbox.shape"), BOX_FILL = Options.get("hitbox.fill");
	private static final Option PLAYERS = Options.get("hitbox.on.players"), ANIMALS = Options.get("hitbox.on.animals"), MONSTERS = Options.get("hitbox.on.monsters"), THINGS = Options.get("hitbox.on.items");
	private static final Option LINE = Options.get("outline"), LINE_COLOR = Options.get("outline.color"), LINE_WIDTH = Options.get("outline.width"), LINE_FILL = Options.get("outline.fill");
	private static final Option LOOT = Options.get("loot"), LOOT_FROM = Options.get("loot.from"), LOOT_LIST = Options.get("loot.list"), LOOT_MINE = Options.get("loot.mine");
	private static final Option TIME = Options.get("time"), HOUR = Options.get("time.hour"), CLEAR = Options.get("clear");
	private static final Option[] BEAMS = { Options.get("loot.uncommon"), Options.get("loot.rare"), Options.get("loot.epic") };
	/** What the player chose. Made again when the list changes, because this is asked for every item in every picture. */
	private static List<String> names = List.of();
	private static Set<Item> mine = Set.of();
	private static final int USUAL = 0xB2FF0000;
	private static int hit = USUAL;
	/** Still used by the picture that is being drawn when the color changes. */
	private static OverlayTexture old;
	private static BlockOutlineRenderState block;

	private Look() { }

	/** What is mixed into the skin of somebody who was hit. The first two digits say how much of the skin stays. */
	public static int hit() {
		return hit;
	}
	/** Once per picture, makes the color again after it was changed. */
	public static void update() {
		int wanted = HIT.active() ? Math.round(255 * (1 - HIT_STRENGTH.number() / 100)) << 24 | (int) (long) HIT_COLOR.get() & 0xFFFFFF : USUAL;
		if (wanted == hit) return;
		hit = wanted;
		var renderer = Minecraft.getInstance().gameRenderer;
		if (old != null) old.close();
		old = renderer.overlayTexture();
		((OverlayAccess) renderer).loom$overlay(new OverlayTexture());
	}

	/** Returns true if Loom draws the outline of this block. */
	public static boolean outline(BlockOutlineRenderState state) {
		block = LINE.active() ? state : null;
		return block != null;
	}
	/** With everything else the game draws as simple shapes. They are hidden behind walls. */
	public static void shapes(Frustum seen, float part) {
		var mc = Minecraft.getInstance();
		if (block != null) {
			int color = (int) (long) LINE_COLOR.get();
			Vec3 at = Vec3.atLowerCornerOf(block.pos());
			float width = LINE_WIDTH.number();
			block.shape().forAllEdges((x0, y0, z0, x1, y1, z1) -> Gizmos.line(at.add(x0, y0, z0), at.add(x1, y1, z1), color, width));
			if (LINE_FILL.get() > 0) {
				int fill = Math.round(LINE_FILL.number() * 2.55f) << 24 | color & 0xFFFFFF;
				// A little bigger, or it would flicker with the block itself.
				for (AABB box : block.shape().toAabbs()) Gizmos.cuboid(box.move(at).inflate(0.002), GizmoStyle.fill(fill));
			}
			block = null;
		}
		// Servers can forbid hitboxes the same way as in Minecraft.
		if (!BOX.active() || mc.level == null || mc.showOnlyReducedInfo()) return;
		for (var e : mc.level.entitiesForRendering()) {
			if (e.isInvisible() || !boxed(e) || e == mc.getCameraEntity() && mc.options.getCameraType().isFirstPerson()) continue;
			AABB box = e.getBoundingBox().move(e.getPosition(part).subtract(e.position()));
			if (seen.isVisible(box)) box(box, (int) (long) (BOX_REACH.active() && e != mc.player && reaches(mc.player, box) ? BOX_NEAR : BOX_COLOR).get());
		}
	}
	public static boolean boxed(Entity e) {
		return (switch (e) {
			case Player p -> PLAYERS;
			case Enemy m -> MONSTERS;
			case LivingEntity l -> ANIMALS;
			default -> THINGS;
		}).active() && (e instanceof LivingEntity || e instanceof ItemEntity);
	}
	/** Whether a hit would count right now if the player aimed at it. Walls are not looked at. */
	public static boolean reaches(Player me, AABB box) {
		if (me == null) return false;
		double far = me.entityInteractionRange();
		return box.distanceToSqr(me.getEyePosition()) < far * far;
	}
	private static void box(AABB b, int color) {
		float width = BOX_WIDTH.number();
		if (BOX_FILL.get() > 0) Gizmos.cuboid(b, GizmoStyle.fill(Math.round(BOX_FILL.number() * 2.55f) << 24 | color & 0xFFFFFF));
		if (BOX_SHAPE.get() == 0) {
			Gizmos.cuboid(b, GizmoStyle.stroke(color, width));
			return;
		}
		double[] x = { b.minX, b.maxX }, y = { b.minY, b.maxY }, z = { b.minZ, b.maxZ };
		double part = Math.min(0.25, Math.min(b.getXsize(), b.getYsize()) * 0.35);
		for (int i = 0; i < 8; i++) {
			int a = i & 1, c = i >> 1 & 1, d = i >> 2;
			Vec3 at = new Vec3(x[a], y[c], z[d]);
			Gizmos.line(at, at.add(a == 0 ? part : -part, 0, 0), color, width);
			Gizmos.line(at, at.add(0, c == 0 ? part : -part, 0), color, width);
			Gizmos.line(at, at.add(0, 0, d == 0 ? part : -part), color, width);
		}
	}

	/** The color of the light over an item on the ground, 0 for none. */
	public static int loot(ItemStack stack) {
		if (!LOOT.active()) return 0;
		if (names != LOOT_LIST.parts()) {
			names = LOOT_LIST.parts();
			mine = BuiltInRegistries.ITEM.stream().filter(i -> names.contains(BuiltInRegistries.ITEM.getKey(i).toString())).collect(Collectors.toSet());
		}
		if (mine.contains(stack.getItem())) return LOOT_MINE.color(0);
		return loot(stack.getRarity().ordinal());
	}
	/** 1 is uncommon, 3 is epic. */
	public static int loot(int rarity) {
		return rarity <= LOOT_FROM.get() ? 0 : BEAMS[Math.min(rarity, 3) - 1].color(0);
	}

	public static long time(long ticks) {
		var mc = Minecraft.getInstance();
		if (!TIME.active() || mc.level == null || mc.level.dimension() != Level.OVERWORLD) return ticks;
		// The day starts at six. The moon keeps its shape.
		return Math.floorDiv(ticks, 24000L) * 24000 + Math.floorMod(Math.round((HOUR.get() - 6) * 1000), 24000);
	}
	public static boolean clear() {
		return CLEAR.active();
	}
}
