package com.beatblock.mixin.client;

import imgui.glfw.ImGuiImplGlfw;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.nio.IntBuffer;

/**
 * imgui-java 1.92.x 针对 LWJGL 3.4 编译，会调用 {@code MemoryUtil.memFree(IntBuffer)}；
 * Minecraft 1.21.11 仍锁定 LWJGL 3.3.3（仅有 {@code memFree(Buffer)}），直接打开 UI 会
 * {@code NoSuchMethodError}。将调用重定向到 3.3.x 可用的 Buffer 重载。
 */
@Mixin(ImGuiImplGlfw.class)
public class ImGuiImplGlfwMixin {
	@Redirect(
		method = "initImpl",
		at = @At(
			value = "INVOKE",
			target = "Lorg/lwjgl/system/MemoryUtil;memFree(Ljava/nio/IntBuffer;)V"
		)
	)
	private void beatblock$memFreeIntBuffer(IntBuffer buffer) {
		MemoryUtil.memFree(buffer);
	}
}
