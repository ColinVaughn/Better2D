package org.texboobcat.better2d.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.shaders.Program;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.texboobcat.better2d.render.PackPatcher;

@Mixin(Program.class)
abstract class ProgramMixin {
    @ModifyArg(
        method = "compileShaderInternal",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/GlStateManager;glShaderSource(ILjava/util/List;)V")
    )
    private static List<String> better2d$instanced(List<String> source, @Local(argsOnly = true) Program.Type type, @Local(argsOnly = true, ordinal = 0) String name) {
        return type == Program.Type.VERTEX ? PackPatcher.patch(name, source) : source;
    }
}
