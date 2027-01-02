package loom.client.ui;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import loom.client.Keys;
import loom.client.Loom;
import loom.client.Option;
import loom.client.mixin.KeyMappingAccess;
import loom.client.mixin.MinecraftAccess;
import loom.client.mixin.OptionInstanceAccess;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

/** Minecraft's own settings and keys, so that one search finds everything. */
final class Vanilla {
	/** Sliders are saved when the menu closes, not at every step. */
	private static boolean unsaved, textures;

	private Vanilla() { }

	static void save() {
		var mc = Minecraft.getInstance();
		if (unsaved) mc.options.save();
		if (textures) {
			((MinecraftAccess) mc).loom$mipmaps(mc.options.mipmapLevels().get());
			mc.delayTextureReload();
		}
		unsaved = textures = false;
	}

	static List<Option> all() {
		List<Option> out = new ArrayList<>();
		var options = Minecraft.getInstance().options;
		for (Method m : options.getClass().getMethods()) {
			if (m.getReturnType() != OptionInstance.class || m.getParameterCount() != 0) continue;
			try {
				Option o = wrap((OptionInstance<?>) m.invoke(options), m.getName());
				if (o != null) out.add(o);
			} catch (ReflectiveOperationException | RuntimeException e) {
				Loom.LOG.warn("Minecraft's option {} is not searchable: {}", m.getName(), e.toString());
			}
		}
		for (KeyMapping key : options.keyMappings) out.add(new Key(key));
		return out;
	}

	@SuppressWarnings("unchecked")
	private static <T> Option wrap(OptionInstance<T> o, String id) {
		var access = (OptionInstanceAccess) (Object) o;
		String name = access.loom$caption().getString();
		// The method name is English, so `fov` is found in every language.
		String words = id.replaceAll("([A-Z])", " $1").toLowerCase(java.util.Locale.ROOT);
		if (o.get() instanceof Boolean) return new Flag(name, words, (OptionInstance<Boolean>) o);
		if (o.values() instanceof OptionInstance.SliderableValueSet<?> set) return new Slider<>(name, words, o, (OptionInstance.SliderableValueSet<T>) set);
		return null;
	}

	private static final class Flag extends Option {
		private final OptionInstance<Boolean> option;
		Flag(String name, String words, OptionInstance<Boolean> option) {
			super("mc." + name, name, "Minecraft", words, Type.TOGGLE);
			this.option = option;
		}
		@Override
		public double get() {
			return option != null && option.get() ? 1 : 0;
		}
		@Override
		public void set(double v) {
			option.set(v != 0);
			Minecraft.getInstance().options.save();
		}
	}

	private static final class Slider<T> extends Option {
		private final OptionInstance<T> option;
		private final OptionInstance.SliderableValueSet<T> values;
		Slider(String name, String words, OptionInstance<T> option, OptionInstance.SliderableValueSet<T> values) {
			super("mc." + name, name, "Minecraft", words, Type.NUMBER);
			this.option = option;
			this.values = values;
			// One step has to reach the next value.
			step = values instanceof OptionInstance.IntRangeBase r ? 1.0 / (r.maxInclusive() - r.minInclusive() + 1) : 0.01;
		}
		@Override
		public double get() {
			return values.toSliderValue(option.get());
		}
		@Override
		public void set(double v) {
			T value = values.fromSliderValue(Math.clamp(v, 0, 1));
			if (value.equals(option.get())) return;
			option.set(value);
			unsaved = true;
			var options = Minecraft.getInstance().options;
			textures |= (Object) option == options.mipmapLevels() || (Object) option == options.maxAnisotropyBit();
		}
		@Override
		public double part() {
			return get();
		}
		@Override
		public void setPart(double p) {
			set(p);
		}
		@Override
		@SuppressWarnings("unchecked")
		public String shown() {
			String all = ((Component) ((OptionInstanceAccess) (Object) option).loom$text().apply(option.get())).getString();
			// Most say "FOV: 90", the name is already on the left.
			return all.startsWith(name + ": ") ? all.substring(name.length() + 2) : all;
		}
	}

	private static final class Key extends Option {
		private final KeyMapping key;
		Key(KeyMapping key) {
			super("key." + key.getName(), Component.translatable(key.getName()).getString(), "Minecraft  >  " + key.getCategory().label().getString(), "key taste " + key.getName().replace('.', ' '), Type.KEY);
			this.key = key;
		}
		@Override
		public double get() {
			var bound = ((KeyMappingAccess) key).loom$key();
			return bound.getType() == InputConstants.Type.MOUSE ? Keys.MOUSE + bound.getValue() : Math.max(bound.getValue(), 0);
		}
		@Override
		public void set(double v) {
			int code = (int) v;
			key.setKey(code == Keys.NONE ? InputConstants.UNKNOWN : (code >= Keys.MOUSE ? InputConstants.Type.MOUSE : InputConstants.Type.KEYBOARD).getOrCreate(code % Keys.MOUSE));
			KeyMapping.resetMapping();
			Minecraft.getInstance().options.save();
		}
	}
}
