package itemshadows;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import itemshadows.LinkData.Link;
import itemshadows.LinkData.Tombstone;
import itemshadows.mixin.CompoundContainerAccessor;

import java.util.Iterator;

/**
 * Toda la lógica de los links. Corre solo en el hilo del servidor.
 *
 * <p>Cada link une un slot del jugador (mano secundaria o barra 1–9) con el slot 1 de un cofre.
 * Estados:
 * <ul>
 *   <li><b>ACTIVO</b>: jugador online y chunk del cofre cargado. Los dos slots son la MISMA
 *   instancia de {@link ItemStack}: la tolva hace {@code grow()} sobre ella y usar el ítem hace
 *   {@code shrink()} sobre ella.</li>
 *   <li><b>SUSPENDIDO</b>: falta el jugador o el cofre. Cada lado tiene su propio objeto; el cofre
 *   tiene una sombra de {@code snapshot} ítems que NO se cuenta como real al re-vincular.</li>
 *   <li><b>DESACTIVADO</b>: no hay link, pero se recuerda el cofre para volver a activarlo.</li>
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

	private static Container loadedContainer(MinecraftServer server, Link link) {
		ServerLevel level = server.getLevel(link.dimension);
		if (level == null) return null;
		return eligible(loadedBlockEntity(level, link.pos));
	}

	/** true si el chunk está cargado (no fuerza la carga). */
	private static boolean isLoaded(ServerLevel level, BlockPos pos) {
		return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
	}

	private static ItemStack playerItem(ServerPlayer p, int invIndex) {
		return p.getInventory().getItem(invIndex);
	}

	private static void setPlayerItem(ServerPlayer p, int invIndex, ItemStack stack) {
		p.getInventory().setItem(invIndex, stack);
	}

	/** ¿La instancia aparece en algún slot del jugador distinto de {@code exceptIndex}, o en el cursor? */
	private static boolean referencedByPlayer(ServerPlayer p, ItemStack stack, int exceptIndex) {
		if (stack.isEmpty()) return false;
		Inventory inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (i != exceptIndex && inv.getItem(i) == stack) return true;
		}
		return p.containerMenu.getCarried() == stack || p.inventoryMenu.getCarried() == stack;
	}

	private static void msg(ServerPlayer p, String text) {
		if (p != null) p.sendSystemMessage(Component.literal("[ItemShadows] " + text));
	}

	private static ServerPlayer online(MinecraftServer server, Link link) {
		return server.getPlayerList().getPlayer(link.player);
	}

	private static String describe(ItemStack s) {
		return s.isEmpty() ? "vacío" : s.getCount() + "× " + s.getHoverName().getString();
	}

	public static String where(Link l) {
		return l.pos.getX() + " " + l.pos.getY() + " " + l.pos.getZ() + " (" + l.dimension.identifier().getPath() + ")";
	}

	private static String name(Link l) {
		return LinkSlot.displayName(l.invIndex);
	}

	/**
	 * Guarda ítems que sobraron: primero en el resto del cofre, después en el inventario del
	 * jugador, y lo que no entre cae a los pies del jugador. Nunca se pierden.
	 */
	private static void stash(ServerPlayer p, Container chest, int skipSlot, ItemStack rest) {
		for (int pass = 0; pass < 2 && !rest.isEmpty(); pass++) {
			for (int i = 0; i < chest.getContainerSize() && !rest.isEmpty(); i++) {
				if (i == skipSlot) continue;
				ItemStack c = chest.getItem(i);
				if (pass == 0 && !c.isEmpty() && ItemStack.isSameItemSameComponents(c, rest)) {
					int move = Math.min(rest.getCount(), c.getMaxStackSize() - c.getCount());
					c.grow(move);
					rest.shrink(move);
				} else if (pass == 1 && c.isEmpty()) {
					chest.setItem(i, rest.copy());
					rest.setCount(0);
				}
			}
		}
		chest.setChanged();
		if (!rest.isEmpty()) p.getInventory().add(rest);
		if (!rest.isEmpty()) Containers.dropItemStack(p.level(), p.getX(), p.getY(), p.getZ(), rest);
	}

	// ------------------------------------------------------------------ crear / activar

	/** Crea (o recrea) el link del slot {@code invIndex} del jugador con el cofre en {@code pos}. */
	public static boolean link(ServerPlayer p, ServerLevel level, BlockPos pos, int invIndex) {
		MinecraftServer server = level.getServer();
		LinkData data = LinkData.get(server);
		if (!LinkSlot.isValid(invIndex)) {
			msg(p, "Slot inválido.");
			return false;
		}
		BlockEntity be = level.getBlockEntity(pos);
		Container chest = eligible(be);
		if (chest == null) {
			msg(p, "Eso no es un cofre ni un barril.");
			return false;
		}

		Link onChest = data.enabledOnChest(level.dimension(), pos);
		Link old = data.get(p.getUUID(), invIndex);
		if (onChest != null && onChest != old) {
			boolean mine = onChest.player.equals(p.getUUID());
			msg(p, "Ese cofre ya está linkeado" + (mine ? " a tu " + name(onChest).toLowerCase() : " a otro jugador")
					+ ". Usá un cofre por link.");
			return false;
		}
		if (old != null) {
			if (old.enabled && old.active && old.boundBe == be) {
				msg(p, name(old) + " ya está linkeada con ese cofre.");
				return false;
			}
			disable(server, old, null);
			data.remove(old);
		}
		applyTombstonesAt(server, level, pos);

		ItemStack o = playerItem(p, invIndex);
		ItemStack c = chest.getItem(CHEST_SLOT);
		if (!o.isEmpty() && !ItemShadowsConfig.isAllowed(o)) {
			msg(p, LinkSlot.displayName(invIndex) + " tiene " + describe(o) + ", que no está en la lista de ítems permitidos.");
			return false;
		}
		if (!c.isEmpty() && !ItemShadowsConfig.isAllowed(c)) {
			msg(p, "El primer slot del cofre tiene " + describe(c) + ", que no está en la lista de ítems permitidos.");
			return false;
		}
		if (!o.isEmpty() && !c.isEmpty() && !ItemStack.isSameItemSameComponents(o, c)) {
			msg(p, LinkSlot.displayName(invIndex) + " y el primer slot del cofre tienen ítems distintos.");
			return false;
		}

		ItemStack shared;
		if (!o.isEmpty() && !c.isEmpty()) {
			// Se juntan en el stack del cofre; lo que no entra se guarda aparte (sin perder nada).
			shared = c;
			int move = Math.min(o.getCount(), shared.getMaxStackSize() - shared.getCount());
			shared.grow(move);
			ItemStack rest = o.copyWithCount(o.getCount() - move);
			setPlayerItem(p, invIndex, shared);
			if (!rest.isEmpty()) {
				stash(p, chest, CHEST_SLOT, rest);
				msg(p, "No entraban juntos en un stack: " + describe(rest) + " se guardaron aparte.");
			}
		} else if (!o.isEmpty()) {
			shared = o;
			chest.setItem(CHEST_SLOT, shared);
		} else if (!c.isEmpty()) {
			shared = c;
			setPlayerItem(p, invIndex, shared);
		} else {
			shared = ItemStack.EMPTY;
			setPlayerItem(p, invIndex, shared);
			chest.setItem(CHEST_SLOT, shared);
		}
		be.setChanged();

		Link link = new Link(p.getUUID(), invIndex, level.dimension(), pos, CHEST_SLOT, shared.getCount(), true);
		activate(link, shared, be);
		data.put(link);
		msg(p, name(link) + " linkeada con el cofre en " + where(link) + ". Ítems: " + describe(shared) + ".");
		return true;
	}

	/** Vuelve a activar un link desactivado, con el cofre que tenía recordado. */
	public static boolean enable(ServerPlayer p, int invIndex) {
		MinecraftServer server = p.level().getServer();
		LinkData data = LinkData.get(server);
		Link link = data.get(p.getUUID(), invIndex);
		if (link == null) {
			msg(p, LinkSlot.displayName(invIndex) + " no tiene ningún cofre recordado. Linkeala mirando un cofre.");
			return false;
		}
		if (link.enabled) {
			msg(p, name(link) + " ya está activada.");
			return false;
		}
		Link onChest = data.enabledOnChest(link.dimension, link.pos);
		if (onChest != null) {
			msg(p, "El cofre en " + where(link) + " ya lo usa otro link.");
			return false;
		}
		ServerLevel level = server.getLevel(link.dimension);
		if (level == null) {
			data.remove(link);
			msg(p, "La dimensión de ese cofre ya no existe.");
			return false;
		}
		if (isLoaded(level, link.pos)) {
			return link(p, level, link.pos, invIndex); // cofre a mano: igual que linkear de cero
		}
		ItemStack o = playerItem(p, invIndex);
		if (!o.isEmpty() && !ItemShadowsConfig.isAllowed(o)) {
			msg(p, name(link) + " tiene " + describe(o) + ", que no está en la lista de ítems permitidos.");
			return false;
		}
		// Cofre lejos: queda SUSPENDIDO con snapshot 0 (todo lo del cofre es real) y se conecta al cargar.
		link.enabled = true;
		link.active = false;
		link.snapshot = 0;
		link.shared = null;
		data.setDirty();
		msg(p, name(link) + " activada. Se conecta cuando cargue el chunk del cofre en " + where(link) + ".");
		return true;
	}

	private static void activate(Link link, ItemStack shared, BlockEntity be) {
		link.enabled = true;
		link.active = true;
		link.shared = shared;
		link.boundBe = be;
		link.snapshot = shared.getCount();
		link.lastCount = shared.getCount();
	}

	// ------------------------------------------------------------------ desactivar / olvidar

	/** Desactiva: los ítems quedan con el JUGADOR; el slot del cofre queda vacío (o su sombra se borra). */
	public static void disable(MinecraftServer server, Link link, String reason) {
		LinkData data = LinkData.get(server);
		if (!link.enabled) return;
		if (link.active) {
			Container c = loadedContainer(server, link);
			if (c != null && c.getItem(link.slot) == link.shared) {
				c.setItem(link.slot, ItemStack.EMPTY);
			}
		} else if (link.snapshot > 0) {
			data.tombstones.add(new Tombstone(link.dimension, link.pos, link.slot, link.snapshot));
		}
		markDisabled(link);
		data.setDirty();
		if (reason != null) msg(online(server, link), reason);
	}

	/** Desactiva: los ítems quedan en el COFRE; el slot del jugador queda vacío. Solo si está activo. */
	public static void disableChestKeeps(MinecraftServer server, Link link, String reason) {
		if (!link.active) {
			disable(server, link, reason);
			return;
		}
		ServerPlayer p = online(server, link);
		if (p != null && playerItem(p, link.invIndex) == link.shared) setPlayerItem(p, link.invIndex, ItemStack.EMPTY);
		markDisabled(link);
		LinkData.get(server).setDirty();
		if (reason != null) msg(p, reason);
	}

	/** Desactiva y además olvida el cofre. */
	public static void forget(MinecraftServer server, Link link, String reason) {
		disable(server, link, reason);
		LinkData.get(server).remove(link);
	}

	private static void markDisabled(Link link) {
		link.enabled = false;
		link.active = false;
		link.shared = null;
		link.boundBe = null;
		link.snapshot = 0;
	}

	// ------------------------------------------------------------------ suspender / re-vincular

	/**
	 * Separa los dos lados guardando cuántos ítems del cofre son sombra.
	 *
	 * @param detachChest true si el cofre sigue cargado (el jugador se va): el cofre pasa a tener
	 *                    una copia independiente para que la tolva no siga tocando el stack del jugador.
	 */
	private static void suspend(MinecraftServer server, Link link, boolean detachChest) {
		if (!link.enabled || !link.active) return;
		ItemStack s = link.shared;
		link.snapshot = s.getCount();
		if (detachChest) {
			Container c = loadedContainer(server, link);
			if (c != null && c.getItem(link.slot) == s) {
				c.setItem(link.slot, s.copy());
			}
			link.shared = null; // el objeto ServerPlayer se descarta; al volver se adopta lo que tenga cargado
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
			markDisabled(link);
			data.setDirty();
			msg(p, "El primer slot del cofre en " + where(link) + " tiene otro ítem (" + describe(c)
					+ "). " + name(link) + " desactivada; tus ítems quedan con vos.");
			return;
		}

		int shadow = c.isEmpty() ? 0 : Math.min(c.getCount(), link.snapshot);
		int extra = c.isEmpty() ? 0 : c.getCount() - shadow; // ítems reales que entraron mientras tanto

		boolean allowed = o.isEmpty() ? (extra == 0 || ItemShadowsConfig.isAllowed(c)) : ItemShadowsConfig.isAllowed(o);
		if (!allowed) {
			if (shadow > 0) {
				c.shrink(shadow);
				if (c.isEmpty()) chest.setItem(link.slot, ItemStack.EMPTY);
				be.setChanged();
			}
			markDisabled(link);
			data.setDirty();
			msg(p, "El ítem de " + name(link).toLowerCase() + " ya no está en la lista de permitidos. Link desactivado sin duplicar.");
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
		if (playerItem(p, link.invIndex) != shared) setPlayerItem(p, link.invIndex, shared);
		be.setChanged();
		if (!leftover.isEmpty()) stash(p, chest, link.slot, leftover);
		activate(link, shared, be);
		data.setDirty();
		ItemShadows.LOGGER.debug("{} de {} re-vinculada: {}", name(link), p.getName().getString(), describe(shared));
	}

	// ------------------------------------------------------------------ tick

	public static void tick(MinecraftServer server) {
		LinkData data = LinkData.get(server);
		if (data.isEmpty() && data.tombstones.isEmpty()) return;

		tickTombstones(server, data);

		for (Link link : data.all()) {
			if (!link.enabled) continue;
			ServerPlayer p = online(server, link);
			if (p == null) {
				suspend(server, link, true);
				continue;
			}
			ServerLevel level = server.getLevel(link.dimension);
			if (level == null) {
				forget(server, link, "La dimensión del cofre de " + name(link).toLowerCase() + " ya no existe. Link borrado.");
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
			// El cofre fue reemplazado/borrado sin pasar por preRemoveSideEffects: el jugador conserva lo suyo.
			markDisabled(link);
			data.remove(link);
			msg(p, "El cofre de " + name(link).toLowerCase() + " ya no está. Link borrado; los ítems quedan con vos.");
			return;
		}

		ItemStack s = link.shared;
		ItemStack o = playerItem(p, link.invIndex);
		ItemStack c = chest.getItem(link.slot);

		// --- lado del jugador
		if (o != s) {
			if (o.isEmpty() && s.isEmpty()) {
				// sigue vacío
			} else if (s.isEmpty() && c == s && ItemShadowsConfig.isAllowed(o) && !referencedByPlayer(p, o, link.invIndex)) {
				// El slot estaba vacío y entraron ítems (los juntaste del piso, shift+clic...): el cofre los adopta.
				chest.setItem(link.slot, o);
				link.shared = o;
				s = o;
				c = o;
			} else {
				// Movió o reemplazó lo que tenía en el slot (tecla F, clic del medio, comandos...).
				disable(server, link, "Cambiaste " + name(link).toLowerCase() + ". Link desactivado sin duplicar.");
				return;
			}
		}

		// --- lado del cofre
		if (c != s) {
			if (s.isEmpty()) {
				if (c.isEmpty()) {
					// nada que hacer
				} else if (ItemShadowsConfig.isAllowed(c) && !referencedByPlayer(p, c, -1)) {
					// La tolva llenó el slot vacío con un stack nuevo: el jugador lo adopta.
					link.shared = c;
					setPlayerItem(p, link.invIndex, c);
					s = c;
				} else {
					markDisabled(link);
					data.setDirty();
					msg(p, "Entró " + describe(c) + " al primer slot del cofre de " + name(link).toLowerCase()
							+ ", que no está en la lista de permitidos. Link desactivado.");
					return;
				}
			} else {
				// Alguien reemplazó el stack del cofre (comando, otro mod...). Son objetos distintos: no hay dupe.
				markDisabled(link);
				data.setDirty();
				msg(p, "El primer slot del cofre de " + name(link).toLowerCase() + " cambió. Link desactivado; tus ítems quedan con vos.");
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
		ItemStack o = playerItem(p, link.invIndex);
		if (link.shared == null) {
			link.shared = o; // recién logueado/activado: lo que hay en el slot es la mitad del jugador
		} else if (o != link.shared) {
			if (o.isEmpty() && link.shared.isEmpty()) {
				link.shared = o;
			} else if (link.shared.isEmpty() && ItemShadowsConfig.isAllowed(o) && !referencedByPlayer(p, o, link.invIndex)) {
				link.shared = o; // entraron ítems al slot vacío: se suman al re-vincular
			} else {
				disable(server, link, "Cambiaste " + name(link).toLowerCase() + ". Link desactivado sin duplicar.");
				return;
			}
		}

		if (!isLoaded(level, link.pos)) return;
		BlockEntity be = loadedBlockEntity(level, link.pos);
		Container chest = eligible(be);
		if (chest == null) {
			markDisabled(link);
			data.remove(link);
			msg(p, "El cofre de " + name(link).toLowerCase() + " en " + where(link) + " ya no está. Link borrado; los ítems quedan con vos.");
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
		if (c.isEmpty() || !ItemShadowsConfig.isAllowed(c)) return;
		c.shrink(Math.min(c.getCount(), t.snapshot()));
		if (c.isEmpty()) chest.setItem(t.slot(), ItemStack.EMPTY);
		be.setChanged();
	}

	// ------------------------------------------------------------------ eventos

	public static void onChunkUnload(ServerLevel level, LevelChunk chunk) {
		LinkData data = LinkData.get(level.getServer());
		ChunkPos cp = chunk.getPos();
		for (Link link : data.all()) {
			if (link.enabled && link.active && link.dimension == level.dimension()
					&& (link.pos.getX() >> 4) == cp.x() && (link.pos.getZ() >> 4) == cp.z()) {
				// El chunk ya se guardó (ChunkMap guarda y después descarga) con la cantidad viva.
				suspend(level.getServer(), link, false);
			}
		}
	}

	public static void onDisconnect(MinecraftServer server, ServerPlayer p) {
		for (Link link : LinkData.get(server).of(p.getUUID())) suspend(server, link, true);
	}

	public static void onServerStopping(MinecraftServer server) {
		for (Link link : LinkData.get(server).all()) suspend(server, link, true);
	}

	/** Antes de morir: los links activos devuelven sus ítems al cofre en vez de soltarlos al piso. */
	public static void onDeath(ServerPlayer p) {
		MinecraftServer server = p.level().getServer();
		int back = 0;
		for (Link link : LinkData.get(server).of(p.getUUID())) {
			if (!link.enabled) continue;
			if (link.active) {
				disableChestKeeps(server, link, null);
				back++;
			} else {
				disable(server, link, null);
			}
		}
		if (back > 0) msg(p, "Moriste: los ítems linkeados volvieron a sus cofres. Links desactivados (activalos de nuevo con K o /itemshadows on).");
	}

	/** Antes de que un cofre suelte su contenido al romperse. */
	public static void onBlockEntityRemoved(BlockEntity be) {
		if (!(be.getLevel() instanceof ServerLevel level) || eligible(be) == null) return;
		MinecraftServer server = level.getServer();
		LinkData data = LinkData.get(server);
		for (Link link : data.all()) {
			if (!link.sameChest(level.dimension(), be.getBlockPos())) continue;
			if (link.enabled && link.active && link.boundBe == be) {
				// Disable vacía el slot del cofre ANTES de que suelte su contenido: los ítems quedan con el jugador.
				forget(server, link, "Rompieron el cofre de " + name(link).toLowerCase() + ". Los ítems quedan con vos.");
			} else if (link.enabled) {
				// Hay una sombra en el cofre: se borra antes de que caiga al piso.
				applyTombstone(level, new Tombstone(link.dimension, link.pos, link.slot, link.snapshot));
				markDisabled(link);
				data.remove(link);
				msg(online(server, link), "Rompieron el cofre de " + name(link).toLowerCase() + ". Link borrado.");
			} else {
				data.remove(link); // desactivado: solo se olvida el cofre
			}
		}
		applyTombstonesAt(server, level, be.getBlockPos());
	}

	/** Clic en un menú: si toca un slot linkeado (del cofre o del jugador), se desactiva antes. */
	public static void onMenuClick(ServerPlayer p, Slot slot, ContainerInput input, int button) {
		MinecraftServer server = p.level().getServer();
		for (Link link : LinkData.get(server).of(p.getUUID())) {
			if (!link.enabled) continue;
			boolean touchesPlayer = (slot != null && slot.container == p.getInventory() && slot.getContainerSlot() == link.invIndex)
					// SWAP: botón 0–8 = tecla numérica, 40 = tecla F; intercambia el slot apuntado con ese slot.
					|| (input == ContainerInput.SWAP && button == link.invIndex);
			if (touchesPlayer) {
				disable(server, link, "Moviste " + name(link).toLowerCase() + " con el mouse o el teclado. Link desactivado sin duplicar.");
			} else if (slot != null && link.active && isLinkedChestSlot(link, slot.container, slot.getContainerSlot())) {
				disableChestKeeps(server, link, "Moviste el slot linkeado del cofre de " + name(link).toLowerCase()
						+ ". Link desactivado; los ítems quedan en el cofre.");
			}
		}
	}

	private static boolean isLinkedChestSlot(Link link, Container container, int index) {
		if (container instanceof CompoundContainer cc) {
			CompoundContainerAccessor acc = (CompoundContainerAccessor) cc;
			Container first = acc.itemshadows$getContainer1();
			if (index < first.getContainerSize()) return isLinkedChestSlot(link, first, index);
			return isLinkedChestSlot(link, acc.itemshadows$getContainer2(), index - first.getContainerSize());
		}
		return container == link.boundBe && index == link.slot;
	}

	/** El inventario de creativo reescribe slots con copias del cliente: se desactivan todos los links. */
	public static void onCreativeSlot(ServerPlayer p) {
		MinecraftServer server = p.level().getServer();
		boolean any = false;
		for (Link link : LinkData.get(server).of(p.getUUID())) {
			if (link.enabled) {
				disable(server, link, null);
				any = true;
			}
		}
		if (any) msg(p, "Usaste el inventario de creativo. Links desactivados sin duplicar.");
	}

	// ------------------------------------------------------------------ consultas

	public static String state(Link link) {
		if (!link.enabled) return "DESACTIVADO";
		return link.active ? "ACTIVO" : "SUSPENDIDO";
	}

	/** Cuántos ítems tiene el link ahora (desde el lado del jugador). */
	public static ItemStack current(ServerPlayer p, Link link) {
		if (link.enabled && link.active && link.shared != null) return link.shared;
		return playerItem(p, link.invIndex);
	}
}
