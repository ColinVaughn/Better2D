package org.texboobcat.better2d.mixin;

import net.minecraft.client.renderer.OutlineBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(OutlineBufferSource.class)
public interface OutlineColorAccessor {
    @Accessor("teamR")
    int better2d$red();

    @Accessor("teamG")
    int better2d$green();

    @Accessor("teamB")
    int better2d$blue();
}
