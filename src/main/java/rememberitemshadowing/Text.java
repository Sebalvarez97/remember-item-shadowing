package rememberitemshadowing;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Textos traducibles que manda el servidor.
 *
 * <p>Se mandan como claves ({@code rememberitemshadowing.msg.*}) con el texto en inglés de respaldo: el
 * cliente con el mod los muestra en su idioma; un cliente sin el mod (o con un idioma que no
 * traducimos) ve el inglés. El inglés se lee de {@code en_us.json}, así hay una sola fuente.
 */
public final class Text {
	private static final Map<String, String> EN = loadEnglish();

	private Text() {}

	private static Map<String, String> loadEnglish() {
		try (InputStream in = Text.class.getResourceAsStream("/assets/" + RememberItemShadowing.MOD_ID + "/lang/en_us.json")) {
			if (in == null) return Map.of();
			try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
				Map<String, String> map = new Gson().fromJson(r, new TypeToken<Map<String, String>>() {}.getType());
				return map == null ? Map.of() : map;
			}
		} catch (Exception e) {
			RememberItemShadowing.LOGGER.warn("No pude leer en_us.json; los mensajes van a mostrar sus claves", e);
			return Map.of();
		}
	}

	/** Texto traducible; {@code key} sin el prefijo {@code rememberitemshadowing.}. */
	public static MutableComponent tr(String key, Object... args) {
		String full = RememberItemShadowing.MOD_ID + "." + key;
		return Component.translatableWithFallback(full, EN.getOrDefault(full, full), args);
	}

	/** "[RIS] " + texto, para el chat. */
	public static Component chat(Component text) {
		return Component.literal("[RIS] ").append(text);
	}

	/** "12× Cohete de fuegos artificiales" o "vacío". */
	public static Component items(ItemStack s) {
		return s.isEmpty() ? tr("empty") : tr("items", s.getCount(), s.getHoverName());
	}

	/** Estado de un link ({@code ACTIVE}, {@code SUSPENDED}, {@code DISABLED}). */
	public static Component state(String code) {
		return tr("state." + code.toLowerCase());
	}
}
