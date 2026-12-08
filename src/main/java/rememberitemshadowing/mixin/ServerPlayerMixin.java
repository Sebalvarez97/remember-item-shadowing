package rememberitemshadowing.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import rememberitemshadowing.LinkManager;

/** die() corre después del tótem y antes de soltar el inventario. */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {
	@Inject(method = "die", at = @At("HEAD"))
	private void rememberitemshadowing$beforeDeath(DamageSource source, CallbackInfo ci) {
		LinkManager.onDeath((ServerPlayer) (Object) this);
	}
}
