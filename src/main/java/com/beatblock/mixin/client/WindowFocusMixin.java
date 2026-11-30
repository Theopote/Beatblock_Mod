package com.beatblock.mixin.client;

import com.beatblock.client.input.BeatBlockInputSystem;
import net.minecraft.client.util.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Window.class)
public class WindowFocusMixin {

	@Inject(method = "onWindowFocusChanged", at = @At("HEAD"))
	private void beatblock$resetInputOnFocusLoss(long window, boolean focused, CallbackInfo ci) {
		if (!focused) {
			BeatBlockInputSystem.resetInputState();
		}
	}
}
