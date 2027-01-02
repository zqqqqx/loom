package loom.client.lyrics;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/**
 * Asks the media controls of Windows what Spotify plays, without any other program. The numbers are places of functions
 * in the interfaces of Windows.Media.Control, they never change. Everything happens on one thread.
 */
final class Windows implements AutoCloseable {
	static final boolean HERE = System.getProperty("os.name", "").startsWith("Windows");
	private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT;
	private static final ValueLayout.OfLong LONG = ValueLayout.JAVA_LONG;
	private static final MemoryLayout PTR = ValueLayout.ADDRESS;

	/** What is playing. Times in milliseconds. */
	record Track(String title, String artist, String album, long length) { }
	record Now(Track track, double at, boolean playing, long read) { }

	private final Arena arena = Arena.ofConfined();
	private final MethodHandle factory, newText, freeText, readText, stream;
	private final MethodHandle one = handle(PTR, PTR), two = handle(PTR, INT, PTR), ask = handle(PTR, PTR, PTR), release = handle(PTR), read = handle(PTR, PTR, INT, PTR);
	private Com manager;

	Windows() throws IOException {
		var base = SymbolLookup.libraryLookup("combase.dll", arena);
		var shell = SymbolLookup.libraryLookup("shcore.dll", arena);
		factory = named(base, "RoGetActivationFactory", PTR, PTR, PTR);
		newText = named(base, "WindowsCreateString", PTR, INT, PTR);
		freeText = named(base, "WindowsDeleteString", PTR);
		stream = named(shell, "CreateStreamOverRandomAccessStream", PTR, PTR, PTR);
		readText = Linker.nativeLinker().downcallHandle(base.find("WindowsGetStringRawBuffer").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS, PTR, PTR));
		// Already started in another way is fine too.
		invoke(named(base, "RoInitialize", INT), 1);
	}
	private static MethodHandle handle(MemoryLayout... in) {
		return Linker.nativeLinker().downcallHandle(FunctionDescriptor.of(INT, in));
	}
	private static MethodHandle named(SymbolLookup in, String name, MemoryLayout... args) {
		return Linker.nativeLinker().downcallHandle(in.find(name).orElseThrow(), FunctionDescriptor.of(INT, args));
	}
	private static int invoke(MethodHandle h, Object... args) throws IOException {
		try {
			return (int) h.invokeWithArguments(args);
		} catch (Throwable t) {
			throw new IOException(t);
		}
	}
	private static void good(int result) throws IOException {
		if (result < 0) throw new IOException("Windows said " + Integer.toHexString(result));
	}

	/** An object of Windows. It is given back when it is closed. */
	private final class Com implements AutoCloseable {
		private final MemorySegment at;

		Com(MemorySegment at) throws IOException {
			if (at.address() == 0) throw new IOException("Nothing there");
			this.at = at;
		}
		private MemorySegment function(int place) {
			return at.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret(8L * (place + 1)).getAtIndex(ValueLayout.ADDRESS, place);
		}
		MemorySegment value(int place, Arena a) throws IOException {
			var out = a.allocate(8);
			good(invoke(one, function(place), at, out));
			return out;
		}
		Com get(int place) throws IOException {
			try (var a = Arena.ofConfined()) {
				return new Com(value(place, a).get(ValueLayout.ADDRESS, 0));
			}
		}
		Com get(int place, int index) throws IOException {
			try (var a = Arena.ofConfined()) {
				var out = a.allocate(8);
				good(invoke(two, function(place), at, index, out));
				return new Com(out.get(ValueLayout.ADDRESS, 0));
			}
		}
		long number(int place) throws IOException {
			try (var a = Arena.ofConfined()) {
				return value(place, a).get(LONG, 0);
			}
		}
		int small(int place) throws IOException {
			try (var a = Arena.ofConfined()) {
				return value(place, a).get(INT, 0);
			}
		}
		String text(int place) throws IOException {
			try (var a = Arena.ofConfined()) {
				var text = value(place, a).get(ValueLayout.ADDRESS, 0);
				var length = a.allocate(8);
				var chars = (MemorySegment) readText.invokeWithArguments(text, length);
				String out = new String(chars.reinterpret(length.get(INT, 0) * 2L).toArray(ValueLayout.JAVA_BYTE), StandardCharsets.UTF_16LE);
				invoke(freeText, text);
				return out;
			} catch (IOException e) {
				throw e;
			} catch (Throwable t) {
				throw new IOException(t);
			}
		}
		Com as(String id) throws IOException {
			try (var a = Arena.ofConfined()) {
				var out = a.allocate(8);
				good(invoke(ask, function(0), at, id(a, id), out));
				return new Com(out.get(ValueLayout.ADDRESS, 0));
			}
		}
		/** Waits for what was asked for here. */
		Com result() throws IOException {
			try (var info = as("00000036-0000-0000-C000-000000000046")) {
				for (int i = 0; info.small(7) == 0; i++) {
					if (i > 600) throw new IOException("Windows takes too long");
					Thread.sleep(5);
				}
			} catch (InterruptedException e) {
				throw new IOException(e);
			}
			return get(8);
		}
		@Override
		public void close() {
			try {
				invoke(release, function(2), at);
			} catch (IOException ignored) { }
		}
	}
	private static MemorySegment id(Arena a, String text) {
		UUID id = UUID.fromString(text);
		var out = a.allocate(16, 8);
		out.set(INT, 0, (int) (id.getMostSignificantBits() >>> 32));
		out.set(ValueLayout.JAVA_SHORT, 4, (short) (id.getMostSignificantBits() >>> 16));
		out.set(ValueLayout.JAVA_SHORT, 6, (short) id.getMostSignificantBits());
		out.set(LONG, 8, Long.reverseBytes(id.getLeastSignificantBits()));
		return out;
	}

	private Com manager() throws IOException {
		if (manager != null) return manager;
		try (var a = Arena.ofConfined()) {
			String name = "Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager";
			var text = a.allocate(8);
			good(invoke(newText, a.allocateFrom(name, StandardCharsets.UTF_16LE), name.length(), text));
			var out = a.allocate(8);
			good(invoke(factory, text.get(ValueLayout.ADDRESS, 0), id(a, "2050c4ee-11a0-57de-aed7-c97c70338245"), out));
			invoke(freeText, text.get(ValueLayout.ADDRESS, 0));
			try (var all = new Com(out.get(ValueLayout.ADDRESS, 0)); var wait = all.get(6)) {
				return manager = wait.result();
			}
		}
	}
	/** Only Spotify. What runs in a browser is nobody's business. */
	private Com spotify() throws IOException {
		try (var list = manager().get(7)) {
			for (int i = 0, n = list.small(7); i < n; i++) {
				var player = list.get(6, i);
				if (player.text(6).toLowerCase(Locale.ROOT).contains("spotify")) return player;
				player.close();
			}
		}
		return null;
	}

	/** Null if Spotify is not open or has no song. */
	Now now() throws IOException {
		try (var player = spotify()) {
			if (player == null) return null;
			try (var wait = player.get(7); var about = wait.result(); var line = player.get(8); var state = player.get(9)) {
				var track = new Track(about.text(6), about.text(9), about.text(10), line.number(7) / 10_000);
				if (track.title.isBlank()) return null;
				boolean playing = state.small(7) == 4;
				double at = line.number(10) / 1e4;
				// Spotify only says now and then where it is, and when that was. In hundreds of nanoseconds since 1601.
				long said = line.number(11) / 10_000 - 11_644_473_600_000L;
				if (playing && said > 0) at += Math.max(0, System.currentTimeMillis() - said);
				return new Now(track, track.length > 0 ? Math.min(at, track.length) : at, playing, System.nanoTime());
			}
		}
	}
	/** The cover as the file Spotify gave to Windows. */
	byte[] cover() throws IOException {
		try (var player = spotify(); var a = Arena.ofConfined()) {
			if (player == null) throw new IOException("Spotify is gone");
			try (var wait = player.get(7); var about = wait.result(); var file = about.get(15); var open = file.get(6); var data = open.result()) {
				var out = a.allocate(8);
				good(invoke(stream, data.at, id(a, "0000000c-0000-0000-C000-000000000046"), out));
				try (var bytes = new Com(out.get(ValueLayout.ADDRESS, 0))) {
					var all = new ByteArrayOutputStream();
					var part = a.allocate(64 << 10);
					var got = a.allocate(8);
					while (all.size() < 8 << 20) {
						good(invoke(read, bytes.function(3), bytes.at, part, (int) part.byteSize(), got));
						int n = got.get(INT, 0);
						if (n == 0) break;
						all.write(part.asSlice(0, n).toArray(ValueLayout.JAVA_BYTE));
					}
					return all.toByteArray();
				}
			}
		}
	}
	@Override
	public void close() {
		if (manager != null) manager.close();
		arena.close();
	}
}
