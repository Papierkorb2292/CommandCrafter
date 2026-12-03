package net.papierkorb2292.command_crafter.mixin.editor.processing;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapLike;
import net.papierkorb2292.command_crafter.editor.processing.codecmod.ExtraDecoderBehavior;
import org.apache.commons.lang3.mutable.MutableObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "com.mojang.serialization.MapCodec$1")
public class MapCodecAssumeMapUnsafeMixin {

    @ModifyExpressionValue(
            method = "decode",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/serialization/DynamicOps;createMap(Ljava/util/stream/Stream;)Ljava/lang/Object;"
            )
    )
    private <T> T command_crafter$keepMapInstanceDuringAnalyzing(T original, DynamicOps<T> ops, MapLike<T> input) {
        // When analyzing codecs, it is important to use the same node instances that are known to the ops.
        // So use the original node instead of creating a new map.
        final var originalMap = new MutableObject<Object>();
        ScopedValue.where(ExtraDecoderBehavior.Companion.getMAP_LIKE_NODE_GETTER(), originalMap).call(input::entries); // The ops using during analyzing will set the mutable object
        if(originalMap.get() != null)
            //noinspection unchecked
            return (T) originalMap.get();
        return original;
    }
}
