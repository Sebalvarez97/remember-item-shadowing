package rememberitemshadowing.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import rememberitemshadowing.LinkManager;

/** Antes de que un cofre suelte su contenido al romperse, saca de él el stack compartido. */
@Mixin(BlockEntity.class)
public abstract class BlockEntityMixin {
	@Inject(method = "preRemoveSideEffects", at = @At("HEAD"))
	private void rememberitemshadowing$beforeDrop(BlockPos pos, BlockState state, CallbackInfo ci) {
		LinkManager.onBlockEntityRemoved((BlockEntity) (Object) this);
	}
}
