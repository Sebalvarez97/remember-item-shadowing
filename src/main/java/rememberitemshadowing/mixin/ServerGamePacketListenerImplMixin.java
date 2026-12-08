package rememberitemshadowing.mixin;

import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import rememberitemshadowing.LinkManager;

/** El inventario de creativo manda copias de los stacks: cortar el link antes de aplicarlas. */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerGamePacketListenerImplMixin {
	@Shadow
	public ServerPlayer player;

	@Inject(method = "handleSetCreativeModeSlot", at = @At("HEAD"))
	private void rememberitemshadowing$beforeCreativeSlot(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
		// El primer llamado llega por el hilo de red y se re-encola en el hilo del servidor.
		if (!player.level().getServer().isSameThread()) return;
		LinkManager.onCreativeSlot(player);
	}
}
