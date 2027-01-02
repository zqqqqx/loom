package loom.client.look;

import loom.client.Option;
import loom.client.Options;
import loom.client.mixin.OverlayAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** How the world looks: color of hits, hitboxes, the outline of blocks, light on loot, time and weather. */
public final class Look {
	private static final Option HIT = Options.get("hit"), HIT_COLOR = Options.get("hit.color"), HIT_STRENGTH = Options.get("hit.strength");
	private static final Option BOX = Options.get("hitbox"), BOX_COLOR = Options.get("hitbox.color"), BOX_WIDTH = Options.get("hitbox.width"), BOX_PLAYERS = Options.get("hitbox.players");
	private static final Option LINE = Options.get("outline"), LINE_COLOR = Options.get("outline.color"), LINE_WIDTH = Options.get("outline.width"), LINE_FILL = Options.get("outline.fill");
	private static final Option LOOT = Options.get("loot"), LOOT_FROM = Options.get("loot.from");
	public static final Option LOOT_HEIGHT = Options.get("loot.height");
	private static final Option TIME = Options.get("time"), HOUR = Options.get("time.hour"), CLEAR = Options.get("clear");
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
		var style = GizmoStyle.stroke((int) (long) BOX_COLOR.get(), BOX_WIDTH.number());
		for (var e : mc.level.entitiesForRendering()) {
			if (e.isInvisible() || BOX_PLAYERS.active() && !(e instanceof Player) || e == mc.getCameraEntity() && mc.options.getCameraType().isFirstPerson()) continue;
			AABB box = e.getBoundingBox().move(e.getPosition(part).subtract(e.position()));
			if (seen.isVisible(box)) Gizmos.cuboid(box, style);
		}
	}

	/** The color of the light over an item on the ground, 0 for none. */
	public static int loot(ItemStack stack) {
		if (!LOOT.active()) return 0;
		int rarity = stack.getRarity().ordinal();
		if (rarity <= LOOT_FROM.get()) return 0;
		return switch (rarity) {
			case 1 -> 0xFFFFD479;
			case 2 -> 0xFF7FE3E0;
			default -> 0xFFFF9AD5;
		};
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
