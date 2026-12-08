package rememberitemshadowing;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * El mod se llamó antes ItemShadows ({@code itemshadows}) y Rocket Link ({@code rocketlink}).
 * Esto mueve lo que haya guardado con un nombre viejo para que nada se pierda:
 * <ul>
 *   <li>{@code config/<viejo>.json} → {@code config/rememberitemshadowing.json}</li>
 *   <li>{@code <mundo>/data/<viejo>/links.dat} → {@code <mundo>/data/rememberitemshadowing/links.dat}</li>
 * </ul>
 * Toma el nombre más reciente que encuentre y nunca pisa un archivo que ya exista.
 */
final class Migration {
	/** Del más nuevo al más viejo. */
	private static final List<String> OLD_IDS = List.of("itemshadows", "rocketlink");

	private Migration() {}

	/** Antes de leer la config. */
	static void config() {
		Path dir = FabricLoader.getInstance().getConfigDir();
		for (String old : OLD_IDS) {
			move(dir.resolve(old + ".json"), dir.resolve(RememberItemShadowing.MOD_ID + ".json"));
		}
	}

	/** En SERVER_STARTING: el mundo todavía no cargó sus datos guardados. */
	static void world(MinecraftServer server) {
		Path data = server.getWorldPath(LevelResource.ROOT).resolve("data");
		for (String old : OLD_IDS) {
			Path oldDir = data.resolve(old);
			move(oldDir.resolve("links.dat"), data.resolve(RememberItemShadowing.MOD_ID).resolve("links.dat"));
			try {
				if (Files.isDirectory(oldDir)) try (var s = Files.list(oldDir)) {
					if (s.findAny().isEmpty()) Files.delete(oldDir);
				}
			} catch (IOException ignored) {
				// una carpeta vacía de más no molesta
			}
		}
	}

	private static void move(Path from, Path to) {
		if (!Files.exists(from) || Files.exists(to)) return;
		try {
			Files.createDirectories(to.getParent());
			Files.move(from, to);
			RememberItemShadowing.LOGGER.info("Migrado desde un nombre viejo del mod: {} → {}", from, to);
		} catch (IOException e) {
			RememberItemShadowing.LOGGER.error("No pude migrar {} → {}", from, to, e);
		}
	}
}
