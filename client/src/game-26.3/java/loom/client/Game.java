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
	/** How pictures are drawn on a screen. */
	public static final com.mojang.renderpearl.api.pipeline.RenderPipeline TEXTURED = RenderPipelines.GUI_TEXTURED;

	private Game() { }

	public static void sprite(GuiGraphicsExtractor g, Identifier sprite, int x, int y, int size) {
		g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, size, size);
	}
	public static void sprite(GuiGraphicsExtractor g, Identifier sprite, int x, int y, int size, float alpha) {
		g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, size, size, alpha);
	}

	public static void sprite(GuiGraphicsExtractor g, net.minecraft.client.renderer.texture.TextureAtlasSprite sprite, int x, int y, int size) {
		g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, size, size);
	}
	/** A picture the game painted itself. Its colors are already multiplied with their alpha. */
	public static void blit(net.minecraft.client.renderer.state.gui.GuiRenderState gui, com.mojang.renderpearl.api.textures.GpuTextureView picture, org.joml.Matrix3x2fc pose, int x0, int y0, int x1, int y1, int color, net.minecraft.client.gui.navigation.ScreenRectangle clip, net.minecraft.client.gui.navigation.ScreenRectangle bounds) {
		var sampler = com.mojang.blaze3d.systems.RenderSystem.getSamplerCache().getRepeat(com.mojang.renderpearl.api.textures.FilterMode.NEAREST);
		gui.addBlitToCurrentLayer(new net.minecraft.client.renderer.state.gui.BlitRenderState(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA, net.minecraft.client.gui.render.TextureSetup.singleTexture(picture, sampler), pose, x0, y0, x1, y1, 0, 1, 1, 0, color, clip, bounds));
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

	/** A key as if it was pressed, for the tests. */
	public static net.minecraft.client.input.KeyEvent key(int key, int letter, int modifiers) {
		return new net.minecraft.client.input.KeyEvent(key, letter, modifiers);
	}

	public abstract static class LoomButton extends net.minecraft.client.gui.components.AbstractButton {
		protected LoomButton(int width, int height, Component name) {
			super(0, 0, width, height, name);
		}
		protected abstract void draw(GuiGraphicsExtractor g);
		@Override
		protected void extractContents(GuiGraphicsExtractor g, int x, int y, float part) {
			draw(g);
		}
		@Override
		protected void updateWidgetNarration(net.minecraft.client.gui.narration.NarrationElementOutput out) {
			defaultButtonNarrationText(out);
		}
	}
	public abstract static class LoomScreen extends Screen {
		protected LoomScreen(String title) {
			super(Component.literal(title));
		}
		protected abstract void draw(GuiGraphicsExtractor g);
		protected final void panorama(GuiGraphicsExtractor g) {
			extractPanorama(g, 0);
		}
		@Override
		public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float d) {
			draw(g);
		}
		@Override
		public void extractBackground(GuiGraphicsExtractor g, int x, int y, float d) { }
	}
}
