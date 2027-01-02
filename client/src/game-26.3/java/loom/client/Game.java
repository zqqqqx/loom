package loom.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
import com.mojang.authlib.services.MinecraftServicesDiscoveryService;
import java.net.Proxy;
import java.util.Optional;
import java.util.function.BiConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.level.material.FogType;

/** What is different in Minecraft 26.3. The same class exists once per game version. */
public final class Game {
	private Game() { }

	public static void sprite(GuiGraphicsExtractor g, Identifier sprite, int x, int y, int size) {
		g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, size, size);
	}
	public static void sprite(GuiGraphicsExtractor g, Identifier sprite, int x, int y, int size, float alpha) {
		g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, size, size, alpha);
	}

	public static MinecraftServicesDiscoveryService services(Proxy proxy) {
		return MinecraftServicesDiscoveryService.create(proxy, true);
	}
	/** Only newer games hold a live connection for friends. */
	public static void closeSignals(Minecraft mc) { }
	/** Makes a picture drawable under this name. Run the answer to throw it away. */
	public static Runnable picture(Identifier name, NativeImage image) {
		var textures = Minecraft.getInstance().getTextureManager();
		textures.register(name, new DynamicTexture(name::toString, image));
		return () -> textures.release(name);
	}
	/** The parts of a text with their style, in order. */
	public static void parts(Component text, BiConsumer<Style, String> each) {
		text.visit((style, s) -> {
			each.accept(style, s);
			return Optional.empty();
		}, Style.EMPTY);
	}
	public static void sound(Holder<SoundEvent> sound, float pitch, float volume) {
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound.value(), pitch, volume));
	}
	public static FogType fluid(Camera camera) {
		return camera.getFluidInCamera();
	}

	public abstract static class LoomScreen extends Screen {
		protected LoomScreen(String title) {
			super(Component.literal(title));
		}
		protected abstract void draw(GuiGraphicsExtractor g);
		@Override
		public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float d) {
			draw(g);
		}
		@Override
		public void extractBackground(GuiGraphicsExtractor g, int x, int y, float d) { }
	}
}
