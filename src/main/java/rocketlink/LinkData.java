package rocketlink;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Registro persistente de links (data/rocketlink_links.dat del mundo).
 *
 * <p>En disco solo se guarda la parte durable: jugador, cofre (dimensión + pos + slot) y
 * {@code snapshot}, que es cuántos ítems del slot del cofre son una "sombra" (copia) de lo
 * que tiene el jugador en la mano. Al cargar, todo link arranca SUSPENDIDO y se re-vincula
 * cuando el jugador está online y el chunk del cofre está cargado.
 */
public final class LinkData extends SavedData {

	/** Un link jugador ⇄ slot de cofre. */
	public static final class Link {
		public final UUID player;
		public final ResourceKey<Level> dimension;
		public final BlockPos pos;
		public final int slot;
		/** Cantidad de ítems del cofre que son sombra de la mano (válido si !active). */
		public int snapshot;

		// --- estado en memoria (no se guarda) ---
		/** true = mano y cofre referencian la MISMA instancia {@link #shared}. */
		public boolean active;
		/** La instancia compartida (activo) o la mitad del jugador (suspendido). null = desconocida. */
		public ItemStack shared;
		/** El block entity al que se vinculó, para detectar si lo reemplazaron. */
		public BlockEntity boundBe;
		public int lastCount = -1;

		public Link(UUID player, ResourceKey<Level> dimension, BlockPos pos, int slot, int snapshot) {
			this.player = player;
			this.dimension = dimension;
			this.pos = pos.immutable();
			this.slot = slot;
			this.snapshot = snapshot;
		}

		/** Lo que se escribe en disco: si está activo, la cantidad viva (el cofre se guarda con ella). */
		int snapshotForSave() {
			if (active && shared != null) return shared.getCount();
			return snapshot;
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
			Level.RESOURCE_KEY_CODEC.fieldOf("dimension").forGetter(l -> l.dimension),
			BlockPos.CODEC.fieldOf("pos").forGetter(l -> l.pos),
			Codec.INT.fieldOf("slot").forGetter(l -> l.slot),
			Codec.INT.fieldOf("snapshot").forGetter(Link::snapshotForSave)
	).apply(i, Link::new));

	private static final Codec<LinkData> CODEC = RecordCodecBuilder.create(i -> i.group(
			LINK_CODEC.listOf().optionalFieldOf("links", List.of()).forGetter(d -> List.copyOf(d.links.values())),
			Tombstone.CODEC.listOf().optionalFieldOf("tombstones", List.of()).forGetter(d -> List.copyOf(d.tombstones))
	).apply(i, LinkData::new));

	public static final SavedDataType<LinkData> TYPE = new SavedDataType<>(
			Identifier.fromNamespaceAndPath(RocketLink.MOD_ID, "links"), LinkData::new, CODEC, null);

	/** Un link por jugador. */
	public final Map<UUID, Link> links = new LinkedHashMap<>();
	public final List<Tombstone> tombstones = new ArrayList<>();

	public LinkData() {}

	private LinkData(List<Link> links, List<Tombstone> tombstones) {
		for (Link l : links) this.links.put(l.player, l);
		this.tombstones.addAll(tombstones);
	}

	public static LinkData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}
}
