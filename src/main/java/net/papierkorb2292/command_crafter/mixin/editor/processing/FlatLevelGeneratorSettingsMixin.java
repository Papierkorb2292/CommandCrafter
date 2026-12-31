package net.papierkorb2292.command_crafter.mixin.editor.processing;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.papierkorb2292.command_crafter.editor.processing.codecmod.ExtraDecoderBehavior;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FlatLevelGeneratorSettings.class)
public class FlatLevelGeneratorSettingsMixin {
    @WrapWithCondition(
            method = "getBiome(Ljava/util/Optional;Lnet/minecraft/core/Holder;)Lnet/minecraft/core/Holder;",
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/slf4j/Logger;error(Ljava/lang/String;)V"
            )
    )
    private static boolean command_crafter$suppressUnknownBiomeLogWhenAnalyzing(Logger instance, String s) {
        return !ExtraDecoderBehavior.Companion.isPresent();
    }
}
