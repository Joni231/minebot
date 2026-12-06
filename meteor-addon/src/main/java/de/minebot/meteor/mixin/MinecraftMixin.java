package de.minebot.meteor.mixin;

import de.minebot.meteor.Miner;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Solange der Bot läuft, übernimmt er das Abbauen selbst. Ohne das würde Minecraft den Abbau jeden Tick
 * abbrechen, weil die linke Maustaste nicht gedrückt ist.
 */
@Mixin(Minecraft.class)
public class MinecraftMixin {
	@Inject(method = "continueAttack(Z)V", at = @At("HEAD"), cancellable = true)
	private void minebotm$continueAttack(boolean breaking, CallbackInfo ci) {
		if (Miner.INSTANCE.isActive()) ci.cancel();
	}
}
