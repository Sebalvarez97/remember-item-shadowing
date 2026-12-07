package itemshadows;

import net.minecraft.world.entity.player.Inventory;

import java.util.ArrayList;
import java.util.List;

/**
 * Slots del jugador que se pueden linkear, identificados por su índice en {@link Inventory}:
 * 0–8 = barra rápida, 40 = mano secundaria.
 */
public final class LinkSlot {
	public static final int OFFHAND = Inventory.SLOT_OFFHAND;

	private LinkSlot() {}

	public static boolean isValid(int invIndex) {
		return invIndex == OFFHAND || (invIndex >= 0 && invIndex < 9);
	}

	/** Todos los slots linkeables, en el orden en que se muestran. */
	public static List<Integer> all() {
		List<Integer> out = new ArrayList<>();
		out.add(OFFHAND);
		for (int i = 0; i < 9; i++) out.add(i);
		return out;
	}

	/** "mano" o "1".."9" → índice; -1 si no es válido. */
	public static int parse(String arg) {
		String a = arg.toLowerCase();
		if (a.equals("mano") || a.equals("offhand") || a.equals("secundaria")) return OFFHAND;
		try {
			int n = Integer.parseInt(a);
			if (n >= 1 && n <= 9) return n - 1;
		} catch (NumberFormatException ignored) {
		}
		return -1;
	}

	/** Nombre para comandos: "mano" o "1".."9". */
	public static String argName(int invIndex) {
		return invIndex == OFFHAND ? "mano" : Integer.toString(invIndex + 1);
	}

	/** Nombre para mostrar. */
	public static String displayName(int invIndex) {
		return invIndex == OFFHAND ? "Mano secundaria" : "Barra " + (invIndex + 1);
	}

	public static List<String> argNames() {
		List<String> out = new ArrayList<>();
		for (int i : all()) out.add(argName(i));
		return out;
	}
}
