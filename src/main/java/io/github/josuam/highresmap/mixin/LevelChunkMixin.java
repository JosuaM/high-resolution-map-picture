package io.github.josuam.highresmap.mixin;

import io.github.josuam.highresmap.share.ChangeWatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Tells the mod that a block is about to change in a loaded chunk, while the column still looks as before. */
@Mixin(LevelChunk.class)
abstract class LevelChunkMixin {
    @Inject(method = "setBlockState", at = @At("HEAD"))
    private void highResMap$beforeChange(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> ci) {
        LevelChunk chunk = (LevelChunk) (Object) this;
        if (chunk.getLevel().isClientSide()) ChangeWatcher.before(chunk, pos);
    }
}
