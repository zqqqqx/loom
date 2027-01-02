package loom.client.pvp;

import java.util.HashMap;
import java.util.Map;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;

/** Counts what happens in a fight: hits, their distance and used totems. Only what the game tells anyway. */
public final class Fight {
	private static final Option OTHERS = Options.get("totems.others"), RESET = Options.get("combo.reset"), HIDE = Options.get("reach.hide"), TOTEMS = Options.get("totems"), COMBO = Options.get("combo"), REACH = Options.get("reach");
	private static final Map<Integer, Integer> POPS = new HashMap<>();
	private static Object player;
	private static int pops, combo;
	private static long hitAt, reachAt, foughtAt;
	private static double reach;

	private Fight() { }

	/** A new life starts counting again. */
	private static void check() {
		var now = Minecraft.getInstance().player;
		if (now == player) return;
		player = now;
		POPS.clear();
		pops = combo = 0;
		reachAt = 0;
	}
	public static void popped(Entity who) {
		if (!TOTEMS.active()) return;
		check();
		var mc = Minecraft.getInstance();
		if (who == mc.player) pops++;
		else if (who instanceof Player p) {
			int n = POPS.merge(p.getId(), 1, Integer::sum);
			if (OTHERS.active()) mc.gui.hud.setOverlayMessage(Component.literal(p.getGameProfile().name() + " used " + n + (n == 1 ? " totem" : " totems")), false);
		}
	}
	public static int pops() {
		check();
		return pops;
	}

	/** The player hit something. */
	public static void attack(Player me, Entity target) {
		if (target instanceof Player || target instanceof Enemy) foughtAt = System.nanoTime();
		if (!REACH.active() || !(target instanceof LivingEntity)) return;
		// Where the crosshair was, or the nearest point of the body if something else caused the hit.
		var at = Minecraft.getInstance().hitResult instanceof EntityHitResult hit && hit.getEntity() == target ? hit.getLocation() : target.getBoundingBox().getCenter();
		reach = me.getEyePosition().distanceTo(at);
		reachAt = System.nanoTime();
	}
	/** Somebody was hurt, by whom the game says. */
	public static void hurt(int who, int by) {
		var me = Minecraft.getInstance().player;
		if (me != null && who == me.getId() && by >= 0 && by != who) foughtAt = System.nanoTime();
		if (!COMBO.active()) return;
		check();
		if (me == null) return;
		if (who == me.getId()) combo = 0;
		else if (by == me.getId()) {
			combo = combo() + 1;
			hitAt = System.nanoTime();
		}
	}
	/** Hit a player or a monster, or was hit, a moment ago. */
	public static boolean busy() {
		return foughtAt != 0 && System.nanoTime() - foughtAt < 8_000_000_000L;
	}
	public static int combo() {
		check();
		return System.nanoTime() - hitAt > RESET.get() * 1e9 ? 0 : combo;
	}
	/** Distance of the last hit, or 0 if that was a while ago. */
	public static double reach() {
		check();
		return reachAt == 0 || System.nanoTime() - reachAt > HIDE.get() * 1e9 ? 0 : reach;
	}
}
