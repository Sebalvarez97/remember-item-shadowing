package rememberitemshadowing;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Registro persistente de links (data/rememberitemshadowing_links.dat del mundo).
 *
 * <p>En disco solo se guarda la parte durable: jugador, slot del jugador, cofre
 * (dimensión + pos + slot), si está habilitado, y {@code snapshot}: cuántos ítems del slot del
 * cofre son una "sombra" (copia) de lo que tiene el jugador. Al cargar, todo link habilitado
 * arranca SUSPENDIDO y se re-vincula cuando el jugador está online y el cofre está cargado.
 *
 * <p>Compatible con v1.0: un link sin {@code player_slot} es de la mano secundaria.
 */
public final class LinkData extends SavedData {

	/** Un link: slot del jugador ⇄ slot de un cofre. */
	public static final class Link {
		public final UUID player;
		/** Índice en el inventario del jugador (ver {@link LinkSlot}). */
		public final int invIndex;
		public final ResourceKey<Level> dimension;
		public final BlockPos pos;
		public final int slot;
		/** Cantidad de ítems del cofre que son sombra del jugador (válido si suspendido). */
		public int snapshot;
		/** false = DESACTIVADO: se recuerda el cofre pero no hay link. */
		public boolean enabled;

		// --- estado en memoria (no se guarda) ---
		/** true = el slot del jugador y el del cofre referencian la MISMA instancia {@link #shared}. */
		public boolean active;
		/** La instancia compartida (activo) o la mitad del jugador (suspendido). null = desconocida. */
		public ItemStack shared;
		/** El block entity al que se vinculó, para detectar si lo reemplazaron. */
		public BlockEntity boundBe;
		public int lastCount = -1;

		public Link(UUID player, int invIndex, ResourceKey<Level> dimension, BlockPos pos, int slot, int snapshot, boolean enabled) {
			this.player = player;
			this.invIndex = invIndex;
			this.dimension = dimension;
			this.pos = pos.immutable();
			this.slot = slot;
			this.snapshot = snapshot;
			this.enabled = enabled;
		}

		/** Lo que se escribe en disco: si está activo, la cantidad viva (el cofre se guarda con ella). */
		int snapshotForSave() {
			if (!enabled) return 0;
			if (active && shared != null) return shared.getCount();
			return snapshot;
		}

		public boolean sameChest(ResourceKey<Level> dim, BlockPos p) {
			return dimension == dim && pos.equals(p);
		}
	}

	/** Un cofre que todavía tiene una sombra que hay que borrar cuando se cargue. */
	public record Tombstone(ResourceKey<Level> dimension, BlockPos pos, int slot, int snapshot) {
		static final Codec<Tombstone> CODEC = RecordCodecBuilder.create(i -> i.group(
				Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(Tombstone::dimension),
				BlockPos.CODEC.fieldOf("pos").forGetter(Tombstone::pos),
				Codec.INT.fieldOf("slot").forGetter(Tombstone::slot),
				Codec.INT.fieldOf("snapshot").forGetter(Tombstone::snapshot)
		).apply(i, Tombstone::new));
	}

	private static final Codec<Link> LINK_CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("player").forGetter(l -> l.player),
			Codec.INT.optionalFieldOf("player_slot", LinkSlot.OFFHAND).forGetter(l -> l.invIndex),
			Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(l -> l.dimension),
			BlockPos.CODEC.fieldOf("pos").forGetter(l -> l.pos),
			Codec.INT.fieldOf("slot").forGetter(l -> l.slot),
			Codec.INT.fieldOf("snapshot").forGetter(Link::snapshotForSave),
			Codec.BOOL.optionalFieldOf("enabled", true).forGetter(l -> l.enabled)
	).apply(i, Link::new));

	private static final Codec<LinkData> CODEC = RecordCodecBuilder.create(i -> i.group(
			LINK_CODEC.listOf().optionalFieldOf("links", List.of()).forGetter(d -> List.copyOf(d.all())),
			Tombstone.CODEC.listOf().optionalFieldOf("tombstones", List.of()).forGetter(d -> List.copyOf(d.tombstones))
	).apply(i, LinkData::new));

	public static final SavedDataType<LinkData> TYPE = new SavedDataType<>(
			Identifier.fromNamespaceAndPath(RememberItemShadowing.MOD_ID, "links"), LinkData::new, CODEC, null);

	/** jugador → (slot del jugador → link). Un link por slot. */
	private final Map<UUID, Map<Integer, Link>> links = new LinkedHashMap<>();
	public final List<Tombstone> tombstones = new ArrayList<>();

	public LinkData() {}

	private LinkData(List<Link> links, List<Tombstone> tombstones) {
		for (Link l : links) {
			if (LinkSlot.isValid(l.invIndex)) put(l);
		}
		this.tombstones.addAll(tombstones);
	}

	public static LinkData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public boolean isEmpty() {
		return links.isEmpty();
	}

	/** Copia de todos los links (se puede modificar el registro mientras se recorre). */
	public List<Link> all() {
		List<Link> out = new ArrayList<>();
		for (Map<Integer, Link> m : links.values()) out.addAll(m.values());
		return out;
	}

	/** Links de un jugador, ordenados por slot. */
	public Collection<Link> of(UUID player) {
		Map<Integer, Link> m = links.get(player);
		return m == null ? List.of() : List.copyOf(m.values());
	}

	public Link get(UUID player, int invIndex) {
		Map<Integer, Link> m = links.get(player);
		return m == null ? null : m.get(invIndex);
	}

	public void put(Link link) {
		links.computeIfAbsent(link.player, k -> new TreeMap<>()).put(link.invIndex, link);
		setDirty();
	}

	public void remove(Link link) {
		Map<Integer, Link> m = links.get(link.player);
		if (m != null && m.get(link.invIndex) == link) {
			m.remove(link.invIndex);
			if (m.isEmpty()) links.remove(link.player);
		}
		setDirty();
	}

	/** El link habilitado que usa ese cofre, de cualquier jugador. */
	public Link enabledOnChest(ResourceKey<Level> dim, net.minecraft.core.BlockPos pos) {
		for (Link l : all()) {
			if (l.enabled && l.sameChest(dim, pos)) return l;
		}
		return null;
	}
}
