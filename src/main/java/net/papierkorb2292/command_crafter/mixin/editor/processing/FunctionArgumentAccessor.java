package net.papierkorb2292.command_crafter.mixin.editor.processing;

import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import net.minecraft.commands.arguments.item.FunctionArgument;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(FunctionArgument.class)
public interface FunctionArgumentAccessor {
    @Accessor
    static DynamicCommandExceptionType getERROR_UNKNOWN_TAG() {
        throw new AssertionError();
    }
    @Accessor
    static DynamicCommandExceptionType getERROR_UNKNOWN_FUNCTION() {
        throw new AssertionError();
    }
}
