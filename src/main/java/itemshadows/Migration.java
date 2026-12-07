package itemshadows;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * El mod antes se llamaba Rocket Link (id {@code rocketlink}). Esto mueve lo que haya guardado con
 * el nombre viejo para que nada se pierda:
 * <ul>
 *   <li>{@code config/rocketlink.json} → {@code config/itemshadows.json}</li>
 *   <li>{@code <mundo>/data/rocketlink/links.dat} → {@code <mundo>/data/itemshadows/links.dat}</li>
 * </ul>
 * Solo mueve si el archivo nuevo no existe; nunca pisa nada.
 */
final class Migration {
	private static final String OLD_ID = "rocketlink";

	private Migration() {}

	/** Antes de leer la config. */
	static void config() {
		Path dir = FabricLoader.getInstance().getConfigDir();
		move(dir.resolve(OLD_ID + ".json"), dir.resolve(ItemShadows.MOD_ID + ".json"));
	}

	/** En SERVER_STARTING: el mundo todavía no cargó sus datos guardados. */
	static void world(MinecraftServer server) {
		Path data = server.getWorldPath(LevelResource.ROOT).resolve("data");
		move(data.resolve(OLD_ID).resolve("links.dat"), data.resolve(ItemShadows.MOD_ID).resolve("links.dat"));
		try {
			Path oldDir = data.resolve(OLD_ID);
			if (Files.isDirectory(oldDir)) try (var s = Files.list(oldDir)) {
				if (s.findAny().isEmpty()) Files.delete(oldDir);
			}
		} catch (IOException ignored) {
			// una carpeta vacía de más no molesta
		}
	}

	private static void move(Path from, Path to) {
		if (!Files.exists(from) || Files.exists(to)) return;
		try {
			Files.createDirectories(to.getParent());
			Files.move(from, to);
			ItemShadows.LOGGER.info("Migrado de Rocket Link: {} → {}", from, to);
		} catch (IOException e) {
			ItemShadows.LOGGER.error("No pude migrar {} → {}", from, to, e);
		}
	}
}
