package loom.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.world.effect.MobEffects;

/** Fire, light and fog. */
public final class Sight {
	private static final Option FIRE = Options.get("fire"), HEIGHT = Options.get("fire.height"), BRIGHT = Options.get("bright"), LEVEL = Options.get("bright.level");
	private static final Option LAND = Options.get("fog.land"), WATER = Options.get("fog.water"), LAVA = Options.get("fog.lava"), SNOW = Options.get("fog.snow");

	private Sight() { }

	public static float fire() {
		return FIRE.active() ? (HEIGHT.number() / 100 - 1) * 0.5f : 0;
	}

	public static void light(LightmapRenderState state) {
		if (BRIGHT.active()) state.nightVisionEffectIntensity = Math.max(state.nightVisionEffectIntensity, LEVEL.number() / 100);
	}

	public static FogData fog(FogData fog) {
		var mc = Minecraft.getInstance();
		// Blindness and darkness stay, without them a player would see what the game hides.
		if (mc.player == null || mc.player.hasEffect(MobEffects.BLINDNESS) || mc.player.hasEffect(MobEffects.DARKNESS)) return fog;
		Option which = switch (Game.fluid(mc.gameRenderer.mainCamera())) {
			case WATER -> WATER;
			case LAVA -> LAVA;
			case POWDER_SNOW -> SNOW;
			default -> LAND;
		};
		if (which.active()) {
			fog.environmentalStart = fog.renderDistanceStart = 1e6f;
			fog.environmentalEnd = fog.renderDistanceEnd = 2e6f;
		}
		return fog;
	}
}
