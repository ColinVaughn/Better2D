package org.texboobcat.better2d.mixin;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public final class Better2DMixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        boolean bench = System.getProperty("better2d.bench") != null
            && Better2DMixinPlugin.class.getResource("/org/texboobcat/better2d/mixin/dev/BenchGameRendererMixin.class") != null;
        if (!bench) return null;
        List<String> mixins = new ArrayList<>(List.of("dev.BenchGameRendererMixin", "dev.BenchOddItemsMixin", "dev.BenchSwapModelMixin"));
        if (Boolean.getBoolean("better2d.bench.hook")) mixins.add("dev.BenchHookMixin");
        if (Boolean.getBoolean("better2d.bench.tilt")) mixins.add("dev.BenchTiltMixin");
        if (Boolean.getBoolean("better2d.bench.nested")) mixins.add("dev.BenchNestedMixin");
        return mixins;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
