package net.papierkorb2292.command_crafter.mixin.editor.debugger;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.resources.Identifier;
import net.papierkorb2292.command_crafter.parser.helper.UtilKt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

import static net.papierkorb2292.command_crafter.helper.UtilKt.getOrNull;
import static net.papierkorb2292.command_crafter.helper.UtilKt.getOrFalse;

//TODO: This totally changes for 26.4
// Create compatibility with adventure-platform-mod
// The mod expects a player entity in CommandManager.makeTreeForSource, which CommandCrafter
// does not provide. This mixin adds a null check when syncing the tree to fix the issue.
@Pseudo
@Mixin(targets = "net.kyori.adventure.platform.fabric.impl.ServerArgumentTypes")
public class ServerArgumentTypesMixin {
    @Inject(
            method = "knownArgumentTypes(Lnet/minecraft/server/level/ServerPlayer;)Ljava/util/Set;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void command_crafter$checkForNullWhenSyncingCommandCrafterTree(ServerPlayer player, CallbackInfoReturnable<Set<Identifier>> cir) {
        var isBuildingTree = getOrFalse(UtilKt.getIS_BUILDING_CLIENTSIDE_COMMAND_TREE());
        if(player == null && isBuildingTree) {
            cir.setReturnValue(Set.of());
        }
    }
}
