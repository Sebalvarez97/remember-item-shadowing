package rememberitemshadowing;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** config/rememberitemshadowing.json — lista de ítems que se pueden linkear. */
public final class RisConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("rememberitemshadowing.json");

	/** Orden de inserción, para mostrarla igual que en el archivo. */
	private static Set<Identifier> whitelist = new LinkedHashSet<>(List.of(Identifier.withDefaultNamespace("firework_rocket")));

	/** Forma del JSON en disco. */
	private static final class Data {
		List<String> whitelist = new ArrayList<>(List.of("minecraft:firework_rocket"));
	}

	private RisConfig() {}

	public static synchronized void load() {
		Data data = new Data();
		try {
			if (Files.exists(FILE)) {
				try (Reader r = Files.newBufferedReader(FILE)) {
					Data read = GSON.fromJson(r, Data.class);
					if (read != null && read.whitelist != null) data = read;
				}
			}
		} catch (IOException | RuntimeException e) {
			RememberItemShadowing.LOGGER.warn("No pude leer {}; uso la lista por defecto", FILE, e);
		}

		Set<Identifier> ids = new LinkedHashSet<>();
		for (String s : data.whitelist) {
			Identifier id = Identifier.tryParse(s);
			if (id != null) ids.add(id);
			else RememberItemShadowing.LOGGER.warn("Ítem inválido en la lista: {}", s);
		}
		whitelist = ids;
		if (!Files.exists(FILE)) save();
		RememberItemShadowing.LOGGER.info("Ítems permitidos: {}", whitelist);
	}

	private static synchronized void save() {
		Data data = new Data();
		data.whitelist = new ArrayList<>();
		for (Identifier id : whitelist) data.whitelist.add(id.toString());
		try {
			Files.createDirectories(FILE.getParent());
			try (Writer w = Files.newBufferedWriter(FILE)) {
				GSON.toJson(data, w);
			}
		} catch (IOException e) {
			RememberItemShadowing.LOGGER.warn("No pude guardar {}", FILE, e);
		}
	}

	public static synchronized boolean isAllowed(ItemStack stack) {
		return !stack.isEmpty() && whitelist.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()));
	}

	public static synchronized List<Identifier> list() {
		return List.copyOf(whitelist);
	}

	/** @return false si ya estaba. */
	public static synchronized boolean add(Identifier id) {
		boolean added = whitelist.add(id);
		if (added) save();
		return added;
	}

	/** @return false si no estaba. */
	public static synchronized boolean remove(Identifier id) {
		boolean removed = whitelist.remove(id);
		if (removed) save();
		return removed;
	}
}
