package com.beatblock.mixin.client;

import com.beatblock.client.EditorWeatherIsolation;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While BeatBlock owns the editor weather session, vanilla rain/thunder gradient
 * updates are recorded as the native baseline and the show presentation is reapplied.
 */
@Mixin(World.class)
public abstract class WorldWeatherIsolationMixin {

	@Inject(method = "setRainGradient", at = @At("HEAD"), cancellable = true)
	private void beatblock$captureNativeRain(float rainGradient, CallbackInfo ci) {
		if (EditorWeatherIsolation.captureNativeRain((World) (Object) this, rainGradient)) {
			ci.cancel();
		}
	}

	@Inject(method = "setThunderGradient", at = @At("HEAD"), cancellable = true)
	private void beatblock$captureNativeThunder(float thunderGradient, CallbackInfo ci) {
		if (EditorWeatherIsolation.captureNativeThunder((World) (Object) this, thunderGradient)) {
			ci.cancel();
		}
	}
}
