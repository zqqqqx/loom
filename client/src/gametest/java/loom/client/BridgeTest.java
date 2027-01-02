package loom.client;

/** Lets the test start the connection once its own launcher listens. */
public final class BridgeTest {
	private BridgeTest() { }
	public static void start() {
		Bridge.start();
	}
}
