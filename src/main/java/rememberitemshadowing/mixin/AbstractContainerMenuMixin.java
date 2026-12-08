package rememberitemshadowing.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import rememberitemshadowing.LinkManager;

/** Antes de procesar un clic en un menú, corta el link si el clic toca un slot linkeado. */
@Mixin(AbstractContainerMenu.class)
public abstract class AbstractContainerMenuMixin {
	@Inject(method = "clicked", at = @At("HEAD"))
	private void rememberitemshadowing$beforeClick(int slotIndex, int button, ContainerInput input, Player player, CallbackInfo ci) {
		if (!(player instanceof ServerPlayer sp)) return;
		AbstractContainerMenu self = (AbstractContainerMenu) (Object) this;
		Slot slot = slotIndex >= 0 && slotIndex < self.slots.size() ? self.slots.get(slotIndex) : null;
		LinkManager.onMenuClick(sp, slot, input, button);
	}
}
