package org.texboobcat.better2d.mixin;

import net.minecraft.client.resources.model.SimpleBakedModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.better2d.render.ItemMesh;
import org.texboobcat.better2d.render.MeshHolder;

@Mixin(SimpleBakedModel.class)
abstract class SimpleBakedModelMixin implements MeshHolder {
    @Unique
    private ItemMesh better2d$mesh;

    @Override
    public ItemMesh better2d$mesh() {
        return better2d$mesh;
    }

    @Override
    public void better2d$setMesh(ItemMesh mesh) {
        better2d$mesh = mesh;
    }
}
