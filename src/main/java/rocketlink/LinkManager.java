package rocketlink;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import rocketlink.LinkData.Link;
import rocketlink.LinkData.Tombstone;
import rocketlink.mixin.CompoundContainerAccessor;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.UUID;

/**
 * Toda la lógica del link. Corre solo en el hilo del servidor.
 *
 * <p>Estados de un link:
 * <ul>
 *   <li><b>ACTIVO</b>: jugador online y chunk del cofre cargado. La mano secundaria y el slot del
 *   cofre son la MISMA instancia de {@link ItemStack}: la tolva hace {@code grow()} sobre ella y
 *   usar un cohete hace {@code shrink()} sobre ella.</li>
 *   <li><b>SUSPENDIDO</b>: falta el jugador o el cofre. Cada lado tiene su propio objeto; el cofre
 *   tiene una sombra de {@code snapshot} ítems que NO se cuenta como real al re-vincular.</li>
 * </ul>
 *
 * <p>Regla anti-dupe: cuando algo hace divergir los dos lados, los ítems quedan de un solo lado.
 */
public final class LinkManager {
	public static final int CHEST_SLOT = 0;

	private LinkManager() {}

	// ------------------------------------------------------------------ utilidades

	/** Cofres y barriles: contenedores "tontos" que no mueven ítems por su cuenta. */
	public static Container eligible(BlockEntity be) {
		if (be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity) return (Container) be;
		return null;
	}

	private static Container loadedContainer(MinecraftServer server, Link link) {
		ServerLevel level = server.getLevel(link.dimension);
		if (level == null || !isLoaded(level, link.pos)) return null;
		return eligible(loadedBlockEntity(level, link.pos));
	}

	/**
	 * Block entity de un chunk YA cargado, sin pedirle nada al ChunkMap.
	 *
	 * <p>{@code level.getBlockEntity()} pasa por {@code getChunk(..., FULL, true)}, que en 26.3
	 * renueva un ticket temporal (nivel 33) cada vez que no acierta el caché de chunks. Llamarlo
	 * en cada tick deja el chunk del cofre cargado para siempre (se ve con Lithium).
	 */
	private static BlockEntity loadedBlockEntity(ServerLevel level, BlockPos pos) {
		LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
		return chunk == null ? null : chunk.getBlockEntity(pos);
	}

	/** true si el chunk está cargado (no fuerza la carga). */
	private static boolean isLoaded(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
	}

	private static ItemStack offhand(ServerPlayer p) {
		return p.getOffhandItem();
	}

	private static void setOffhand(ServerPlayer p, ItemStack stack) {
		p.setItemInHand(InteractionHand.OFF_HAND, stack);
	}

	/** ¿La instancia aparece en algún slot del jugador (fuera de la mano secundaria) o en el cursor? */
	private static boolean referencedByPlayer(ServerPlayer p, ItemStack stack) {
		if (stack.isEmpty()) return false;
		Inventory inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (i != Inventory.SLOT_OFFHAND && inv.getItem(i) == stack) return true;
		}
		return p.containerMenu.getCarried() == stack || p.inventoryMenu.getCarried() == stack;
	}

	private static void msg(ServerPlayer p, String text) {
		if (p != null) p.sendSystemMessage(Component.literal("[RocketLink] " + text));
	}

	private static String describe(ItemStack s) {
		return s.isEmpty() ? "vacío" : s.getCount() + "× " + s.getHoverName().getString();
	}

	private static String where(Link l) {
		return l.pos.getX() + " " + l.pos.getY() + " " + l.pos.getZ() + " (" + l.dimension.identifier() + ")";
	}

	// ------------------------------------------------------------------ crear link

	/** Crea el link mano secundaria ⇄ slot 0 del cofre en {@code pos}. */
	public static boolean link(ServerPlayer p, ServerLevel level, BlockPos pos) {
		MinecraftServer server = level.getServer();
		LinkData data = LinkData.get(server);
		BlockEntity be = level.getBlockEntity(pos);
		Container chest = eligible(be);
		if (chest == null) {
			msg(p, "Eso no es un cofre ni un barril.");
			return false;
		}

		Link old = data.links.get(p.getUUID());
		if (old != null) {
			if (old.active && old.boundBe == be) {
				msg(p, "Ya estás linkeado con ese cofre.");
				return false;
			}
			unlinkPlayerKeeps(server, old, null);
		}
		applyTombstonesAt(server, level, pos);

		ItemStack o = offhand(p);
		ItemStack c = chest.getItem(CHEST_SLOT);
		if (!o.isEmpty() && !RocketLinkConfig.isAllowed(o)) {
			msg(p, "La mano secundaria tiene " + describe(o) + ", que no está en la whitelist.");
			return false;
		}
		if (!c.isEmpty() && !RocketLinkConfig.isAllowed(c)) {
			msg(p, "El primer slot del cofre tiene " + describe(c) + ", que no está en la whitelist.");
			return false;
		}
		if (!o.isEmpty() && !c.isEmpty()) {
			if (!ItemStack.isSameItemSameComponents(o, c)) {
				msg(p, "La mano y el primer slot del cofre tienen ítems distintos.");
				return false;
			}
			if (o.getCount() + c.getCount() > c.getMaxStackSize()) {
				msg(p, "La mano y el primer slot del cofre no entran juntos en un stack. Vaciá uno.");
				return false;
			}
		}

		ItemStack shared;
		if (!o.isEmpty() && !c.isEmpty()) {
			shared = c;
			shared.grow(o.getCount());
			setOffhand(p, shared);
		} else if (!o.isEmpty()) {
			shared = o;
			chest.setItem(CHEST_SLOT, shared);
		} else if (!c.isEmpty()) {
			shared = c;
			setOffhand(p, shared);
		} else {
			shared = ItemStack.EMPTY;
			setOffhand(p, shared);
			chest.setItem(CHEST_SLOT, shared);
		}
		be.setChanged();

		Link link = new Link(p.getUUID(), level.dimension(), pos, CHEST_SLOT, shared.getCount());
		activate(link, shared, be);
		data.links.put(link.player, link);
		data.setDirty();
		msg(p, "Linkeado con el cofre en " + where(link) + ". Mano: " + describe(shared) + ".");
		return true;
	}

	private static void activate(Link link, ItemStack shared, BlockEntity be) {
		link.active = true;
		link.shared = shared;
		link.boundBe = be;
		link.snapshot = shared.getCount();
		link.lastCount = shared.getCount();
	}

	// ------------------------------------------------------------------ cortar link

	/** Corta el link: los ítems quedan en la MANO; el slot del cofre queda vacío (o su sombra se borra). */
	public static void unlinkPlayerKeeps(MinecraftServer server, Link link, String reason) {
		LinkData data = LinkData.get(server);
		if (link.active) {
			Container c = loadedContainer(server, link);
			if (c != null && c.getItem(link.slot) == link.shared) {
				c.setItem(link.slot, ItemStack.EMPTY);
			}
		} else if (link.snapshot > 0) {
			data.tombstones.add(new Tombstone(link.dimension, link.pos, link.slot, link.snapshot));
		}
		data.links.remove(link.player);
		data.setDirty();
		if (reason != null) msg(server.getPlayerList().getPlayer(link.player), reason);
	}

	/** Corta el link: los ítems quedan en el COFRE; la mano queda vacía. Solo si está activo. */
	public static void unlinkChestKeeps(MinecraftServer server, Link link, String reason) {
		if (!link.active) {
			unlinkPlayerKeeps(server, link, reason);
			return;
		}
		ServerPlayer p = server.getPlayerList().getPlayer(link.player);
		if (p != null && offhand(p) == link.shared) setOffhand(p, ItemStack.EMPTY);
		LinkData data = LinkData.get(server);
		data.links.remove(link.player);
		data.setDirty();
		if (reason != null) msg(p, reason);
	}

	// ------------------------------------------------------------------ suspender / re-vincular

	/**
	 * Separa los dos lados guardando cuántos ítems del cofre son sombra.
	 *
	 * @param detachChest true si el cofre sigue cargado (el jugador se va): el cofre pasa a tener
	 *                    una copia independiente para que la tolva no siga tocando el stack del jugador.
	 */
	private static void suspend(MinecraftServer server, Link link, boolean detachChest) {
		if (!link.active) return;
		ItemStack s = link.shared;
		link.snapshot = s.getCount();
		if (detachChest) {
			Container c = loadedContainer(server, link);
			if (c != null && c.getItem(link.slot) == s) {
				c.setItem(link.slot, s.copy());
			}
			link.shared = null; // el objeto ServerPlayer se descarta; al volver se adopta la mano cargada
		}
		link.active = false;
		link.boundBe = null;
		LinkData.get(server).setDirty();
	}

	/** Re-vincula un link suspendido: jugador online y cofre cargado. */
	private static void relink(MinecraftServer server, LinkData data, Link link, ServerPlayer p,
							   ServerLevel level, BlockEntity be, Container chest) {
		ItemStack o = link.shared;
		ItemStack c = chest.getItem(link.slot);
		boolean compatible = c.isEmpty() || o.isEmpty() || ItemStack.isSameItemSameComponents(o, c);

		if (!compatible) {
			// Alguien puso otra cosa en el slot del cofre: no es nuestra sombra, no se toca.
			data.links.remove(link.player);
			data.setDirty();
			msg(p, "El primer slot del cofre en " + where(link) + " tiene otro ítem (" + describe(c)
					+ "). Link cortado; tus ítems quedan en la mano.");
			return;
		}

		int shadow = c.isEmpty() ? 0 : Math.min(c.getCount(), link.snapshot);
		int extra = c.isEmpty() ? 0 : c.getCount() - shadow; // ítems reales que entraron mientras tanto

		boolean allowed = o.isEmpty() ? (extra == 0 || RocketLinkConfig.isAllowed(c)) : RocketLinkConfig.isAllowed(o);
		if (!allowed) {
			if (shadow > 0) {
				c.shrink(shadow);
				if (c.isEmpty()) chest.setItem(link.slot, ItemStack.EMPTY);
				be.setChanged();
			}
			data.links.remove(link.player);
			data.setDirty();
			msg(p, "El ítem ya no está en la whitelist. Link cortado sin duplicar.");
			return;
		}

		ItemStack shared;
		ItemStack leftover = ItemStack.EMPTY;
		if (!o.isEmpty()) {
			shared = o;
			int add = Math.min(extra, shared.getMaxStackSize() - shared.getCount());
			shared.grow(add);
			if (extra - add > 0) leftover = c.copyWithCount(extra - add);
		} else if (extra > 0) {
			shared = c.copyWithCount(extra);
		} else {
			shared = ItemStack.EMPTY;
		}

		chest.setItem(link.slot, shared);
		if (offhand(p) != shared) setOffhand(p, shared);
		be.setChanged();
		if (!leftover.isEmpty()) {
			BlockPos pos = link.pos;
			Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, leftover);
		}
		activate(link, shared, be);
		data.setDirty();
		RocketLink.LOGGER.debug("Link de {} re-vinculado: {}", p.getName().getString(), describe(shared));
	}

	// ------------------------------------------------------------------ tick

	public static void tick(MinecraftServer server) {
		LinkData data = LinkData.get(server);
		if (data.links.isEmpty() && data.tombstones.isEmpty()) return;

		tickTombstones(server, data);

		for (Link link : new ArrayList<>(data.links.values())) {
			ServerPlayer p = server.getPlayerList().getPlayer(link.player);
			if (p == null) {
				suspend(server, link, true);
				continue;
			}
			ServerLevel level = server.getLevel(link.dimension);
			if (level == null) {
				unlinkPlayerKeeps(server, link, "La dimensión del cofre ya no existe. Link cortado.");
				continue;
			}
			if (link.active) tickActive(server, data, link, p, level);
			else tickSuspended(server, data, link, p, level);
		}
	}

	private static void tickActive(MinecraftServer server, LinkData data, Link link, ServerPlayer p, ServerLevel level) {
		if (!isLoaded(level, link.pos)) {
			suspend(server, link, false);
			return;
		}
		BlockEntity be = loadedBlockEntity(level, link.pos);
		Container chest = eligible(be);
		if (chest == null || be != link.boundBe || be.isRemoved()) {
			// El cofre fue reemplazado/borrado sin pasar por preRemoveSideEffects: la mano conserva lo suyo.
			data.links.remove(link.player);
			data.setDirty();
			msg(p, "El cofre en " + where(link) + " ya no está. Link cortado; los ítems quedan en tu mano.");
			return;
		}

		ItemStack s = link.shared;
		ItemStack o = offhand(p);
		ItemStack c = chest.getItem(link.slot);

		// --- lado de la mano
		if (o != s && !(o.isEmpty() && s.isEmpty())) {
			// El jugador movió/reemplazó lo que tenía en la mano (tecla F, comandos, etc.)
			unlinkPlayerKeeps(server, link, "Cambiaste la mano secundaria. Link cortado sin duplicar.");
			return;
		}

		// --- lado del cofre
		if (c != s) {
			if (s.isEmpty()) {
				if (c.isEmpty()) {
					// nada que hacer
				} else if (RocketLinkConfig.isAllowed(c) && !referencedByPlayer(p, c)) {
					// La tolva llenó el slot vacío con un stack nuevo: la mano lo adopta.
					link.shared = c;
					setOffhand(p, c);
					s = c;
				} else {
					data.links.remove(link.player);
					data.setDirty();
					msg(p, "Entró " + describe(c) + " al primer slot del cofre, que no está en la whitelist. Link cortado.");
					return;
				}
			} else {
				// Alguien reemplazó el stack del cofre (comando, otro mod...). Son objetos distintos: no hay dupe.
				data.links.remove(link.player);
				data.setDirty();
				msg(p, "El primer slot del cofre cambió. Link cortado; los ítems de tu mano quedan en tu mano.");
				return;
			}
		}

		// Mantener el chunk del cofre "sucio" para que cada guardado/descarga escriba la cantidad viva,
		// en el mismo instante en que se toma el snapshot. Así la sombra en disco nunca queda desfasada.
		LevelChunk chunk = level.getChunkSource().getChunkNow(link.pos.getX() >> 4, link.pos.getZ() >> 4);
		if (chunk != null) chunk.markUnsaved();
		data.setDirty();

		if (s.getCount() != link.lastCount) {
			link.lastCount = s.getCount();
			be.setChanged(); // comparadores
		}
	}

	private static void tickSuspended(MinecraftServer server, LinkData data, Link link, ServerPlayer p, ServerLevel level) {
		ItemStack o = offhand(p);
		if (link.shared == null) {
			link.shared = o; // recién logueado/cargado: la mano cargada es la mitad del jugador
		} else if (o != link.shared) {
			if (o.isEmpty() && link.shared.isEmpty()) {
				link.shared = o;
			} else {
				unlinkPlayerKeeps(server, link, "Cambiaste la mano secundaria. Link cortado sin duplicar.");
				return;
			}
		}

		if (!isLoaded(level, link.pos)) return;
		BlockEntity be = loadedBlockEntity(level, link.pos);
		Container chest = eligible(be);
		if (chest == null) {
			data.links.remove(link.player);
			data.setDirty();
			msg(p, "El cofre en " + where(link) + " ya no está. Link cortado; los ítems quedan en tu mano.");
			return;
		}
		relink(server, data, link, p, level, be, chest);
	}

	private static void tickTombstones(MinecraftServer server, LinkData data) {
		Iterator<Tombstone> it = data.tombstones.iterator();
		while (it.hasNext()) {
			Tombstone t = it.next();
			ServerLevel level = server.getLevel(t.dimension());
			if (level == null) {
				it.remove();
				data.setDirty();
				continue;
			}
			if (!isLoaded(level, t.pos())) continue;
			applyTombstone(level, t);
			it.remove();
			data.setDirty();
		}
	}

	private static void applyTombstonesAt(MinecraftServer server, ServerLevel level, BlockPos pos) {
		LinkData data = LinkData.get(server);
		data.tombstones.removeIf(t -> {
			if (t.dimension() != level.dimension() || !t.pos().equals(pos)) return false;
			applyTombstone(level, t);
			data.setDirty();
			return true;
		});
	}

	/** Borra del cofre la sombra que quedó de un link cortado mientras estaba descargado. */
	private static void applyTombstone(ServerLevel level, Tombstone t) {
		BlockEntity be = loadedBlockEntity(level, t.pos());
		Container chest = eligible(be);
		if (chest == null) return;
		ItemStack c = chest.getItem(t.slot());
		if (c.isEmpty() || !RocketLinkConfig.isAllowed(c)) return;
		c.shrink(Math.min(c.getCount(), t.snapshot()));
		if (c.isEmpty()) chest.setItem(t.slot(), ItemStack.EMPTY);
		be.setChanged();
	}

	// ------------------------------------------------------------------ eventos

	public static void onChunkUnload(ServerLevel level, LevelChunk chunk) {
		LinkData data = LinkData.get(level.getServer());
		ChunkPos cp = chunk.getPos();
		for (Link link : data.links.values()) {
			if (link.active && link.dimension == level.dimension()
					&& (link.pos.getX() >> 4) == cp.x() && (link.pos.getZ() >> 4) == cp.z()) {
				// El chunk ya se guardó (ChunkMap guarda y después descarga) con la cantidad viva.
				suspend(level.getServer(), link, false);
			}
		}
	}

	public static void onDisconnect(MinecraftServer server, ServerPlayer p) {
		Link link = LinkData.get(server).links.get(p.getUUID());
		if (link != null) suspend(server, link, true);
	}

	public static void onServerStopping(MinecraftServer server) {
		for (Link link : LinkData.get(server).links.values()) suspend(server, link, true);
	}

	/** Antes de morir: si está activo, los ítems vuelven al cofre en vez de caer al piso. */
	public static void onDeath(ServerPlayer p) {
		MinecraftServer server = p.level().getServer();
		Link link = LinkData.get(server).links.get(p.getUUID());
		if (link == null) return;
		if (link.active) unlinkChestKeeps(server, link, "Moriste: los ítems linkeados quedaron en el cofre. Link cortado.");
		else unlinkPlayerKeeps(server, link, "Moriste. Link cortado.");
	}

	/** Antes de que un cofre suelte su contenido al romperse. */
	public static void onBlockEntityRemoved(BlockEntity be) {
		if (!(be.getLevel() instanceof ServerLevel level) || eligible(be) == null) return;
		MinecraftServer server = level.getServer();
		LinkData data = LinkData.get(server);
		for (Link link : new ArrayList<>(data.links.values())) {
			if (link.active && link.boundBe == be) {
				unlinkPlayerKeeps(server, link, "Rompieron el cofre linkeado. Los ítems quedan en tu mano.");
			} else if (!link.active && link.dimension == level.dimension() && link.pos.equals(be.getBlockPos())) {
				// Hay una sombra en el cofre: se borra antes de que caiga al piso.
				applyTombstone(level, new Tombstone(link.dimension, link.pos, link.slot, link.snapshot));
				data.links.remove(link.player);
				data.setDirty();
				msg(server.getPlayerList().getPlayer(link.player), "Rompieron el cofre linkeado. Link cortado.");
			}
		}
		applyTombstonesAt(server, level, be.getBlockPos());
	}

	/** Clic en un menú: si toca el slot linkeado (del cofre o la mano secundaria), se corta el link antes. */
	public static void onMenuClick(ServerPlayer p, Slot slot, boolean swapsWithOffhand) {
		MinecraftServer server = p.level().getServer();
		Link link = LinkData.get(server).links.get(p.getUUID());
		if (link == null) return;

		boolean touchesOffhand = swapsWithOffhand
				|| (slot != null && slot.container == p.getInventory() && slot.getContainerSlot() == Inventory.SLOT_OFFHAND);
		if (touchesOffhand) {
			unlinkPlayerKeeps(server, link, "Moviste la mano secundaria con el mouse. Link cortado sin duplicar.");
			return;
		}
		if (slot != null && link.active && isLinkedChestSlot(link, slot.container, slot.getContainerSlot())) {
			unlinkChestKeeps(server, link, "Moviste el slot linkeado del cofre. Link cortado; los ítems quedan en el cofre.");
		}
	}

	private static boolean isLinkedChestSlot(Link link, Container container, int index) {
		if (container instanceof CompoundContainer cc) {
			CompoundContainerAccessor acc = (CompoundContainerAccessor) cc;
			Container first = acc.rocketlink$getContainer1();
			if (index < first.getContainerSize()) return isLinkedChestSlot(link, first, index);
			return isLinkedChestSlot(link, acc.rocketlink$getContainer2(), index - first.getContainerSize());
		}
		return container == link.boundBe && index == link.slot;
	}

	/** El inventario de creativo reescribe slots con copias del cliente: se corta el link y el cofre se vacía. */
	public static void onCreativeSlot(ServerPlayer p) {
		MinecraftServer server = p.level().getServer();
		Link link = LinkData.get(server).links.get(p.getUUID());
		if (link != null) {
			unlinkPlayerKeeps(server, link, "Usaste el inventario de creativo. Link cortado sin duplicar.");
		}
	}

	public static Link get(MinecraftServer server, UUID player) {
		return LinkData.get(server).links.get(player);
	}

	public static String status(MinecraftServer server, ServerPlayer p) {
		Link link = get(server, p.getUUID());
		if (link == null) return "Sin link.";
		String state = link.active ? "ACTIVO" : "SUSPENDIDO (cofre descargado o esperando re-vincular)";
		String items = link.active ? describe(link.shared) : describe(offhand(p));
		return "Cofre en " + where(link) + ", slot " + (link.slot + 1) + ". Estado: " + state + ". Mano: " + items + ".";
	}
}
