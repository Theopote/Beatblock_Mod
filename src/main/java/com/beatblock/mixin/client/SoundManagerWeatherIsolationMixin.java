package com.beatblock.mixin.client;

import com.beatblock.client.EditorWeatherSoundGate;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundManager;
import net.minecraft.client.sound.SoundSystem;
import net.minecraft.client.sound.TickableSoundInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Drops vanilla weather sounds while the editor weather session is active.
 * Immediate play, delayed play, and next-tick queue share one gate.
 */
@Mixin(SoundManager.class)
public abstract class SoundManagerWeatherIsolationMixin {

	@Inject(method = "play(Lnet/minecraft/client/sound/SoundInstance;)Lnet/minecraft/client/sound/SoundSystem$PlayResult;",
		at = @At("HEAD"), cancellable = true)
	private void beatblock$blockImmediateWeather(SoundInstance sound, CallbackInfoReturnable<SoundSystem.PlayResult> cir) {
		if (EditorWeatherSoundGate.shouldBlock(sound)) {
			cir.setReturnValue(SoundSystem.PlayResult.NOT_STARTED);
		}
	}

	@Inject(method = "play(Lnet/minecraft/client/sound/SoundInstance;I)V", at = @At("HEAD"), cancellable = true)
	private void beatblock$blockDelayedWeather(SoundInstance sound, int delay, CallbackInfo ci) {
		if (EditorWeatherSoundGate.shouldBlock(sound)) {
			ci.cancel();
		}
	}

	@Inject(method = "playNextTick", at = @At("HEAD"), cancellable = true)
	private void beatblock$blockQueuedWeather(TickableSoundInstance sound, CallbackInfo ci) {
		if (EditorWeatherSoundGate.shouldBlock(sound)) {
			ci.cancel();
		}
	}
}
