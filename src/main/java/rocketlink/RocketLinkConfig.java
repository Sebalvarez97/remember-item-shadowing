package rocketlink;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** config/rocketlink.json — whitelist de ítems que se pueden linkear. */
public final class RocketLinkConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("rocketlink.json");

	private static Set<Identifier> whitelist = Set.of(Identifier.withDefaultNamespace("firework_rocket"));

	/** Forma del JSON en disco. */
	private static final class Data {
		List<String> whitelist = new ArrayList<>(List.of("minecraft:firework_rocket"));
	}

	private RocketLinkConfig() {}

	public static void load() {
		Data data = new Data();
		try {
			if (Files.exists(FILE)) {
				try (Reader r = Files.newBufferedReader(FILE)) {
					Data read = GSON.fromJson(r, Data.class);
					if (read != null && read.whitelist != null) data = read;
				}
			} else {
				Files.createDirectories(FILE.getParent());
				try (Writer w = Files.newBufferedWriter(FILE)) {
					GSON.toJson(data, w);
				}
			}
		} catch (IOException | RuntimeException e) {
			RocketLink.LOGGER.warn("No pude leer {}; uso la whitelist por defecto", FILE, e);
		}

		Set<Identifier> ids = new HashSet<>();
		for (String s : data.whitelist) {
			Identifier id = Identifier.tryParse(s);
			if (id != null) ids.add(id);
			else RocketLink.LOGGER.warn("Ítem inválido en la whitelist: {}", s);
		}
		whitelist = Set.copyOf(ids);
		RocketLink.LOGGER.info("Whitelist: {}", whitelist);
	}

	public static boolean isAllowed(ItemStack stack) {
		return !stack.isEmpty() && whitelist.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()));
	}
}
