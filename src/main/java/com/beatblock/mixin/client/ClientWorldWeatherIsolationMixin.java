package com.beatblock.mixin.client;

import com.beatblock.client.EditorWeatherIsolation;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hide native lightning sky flashes while the editor isolates weather, unless the
 * current BeatBlock presentation is a storm.
 */
@Mixin(ClientWorld.class)
public abstract class ClientWorldWeatherIsolationMixin {

	@Inject(method = "getLightningTicksLeft", at = @At("HEAD"), cancellable = true)
	private void beatblock$suppressNativeLightningFlash(CallbackInfoReturnable<Integer> cir) {
		if (EditorWeatherIsolation.suppressNativeLightning()) {
			cir.setReturnValue(0);
		}
	}
}
