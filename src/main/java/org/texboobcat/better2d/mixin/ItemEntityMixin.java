package org.texboobcat.better2d.mixin;

import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.better2d.render.ItemState;

@Mixin(ItemEntity.class)
abstract class ItemEntityMixin implements ItemState.Holder {
    @Unique
    private ItemState better2d$state;

    @Override
    public ItemState better2d$state() {
        if (better2d$state == null) better2d$state = new ItemState();
        return better2d$state;
    }
}
