package loom.client.look;

/** An item on the ground that carries the color of its light. */
public interface Lit {
	int loom$light();
	void loom$light(int color);
}
