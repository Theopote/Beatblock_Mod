package com.beatblock;

import com.beatblock.client.export.ClientThreadExecutor;
import com.beatblock.client.export.VideoExportCoordinator;
import com.beatblock.client.BeatBlockClientDriver;
import com.beatblock.client.BeatBlockUIScreen;
import com.beatblock.client.camera.CameraPathWorldRenderer;
import com.beatblock.client.layer.BuildLayerWorldStore;
import com.beatblock.client.render.BeatBlockAnimatedBlocksRenderer;
import com.beatblock.client.render.BeatBlockHoverOutlineRenderer;
import com.beatblock.client.render.BeatBlockSelectedBlocksRenderer;
import com.beatblock.client.render.BeatBlockSelectionRenderer;
import com.beatblock.client.selection.BeatBlockLassoInteraction;
import com.beatblock.client.selection.BeatBlockSelectionBrushTick;
import com.beatblock.ui.EditorScreen;
import com.beatblock.ui.HUD;
import com.beatblock.ui.ImportScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BeatBlockClient implements ClientModInitializer {
	public static final Logger LOGGER = LoggerFactory.getLogger(BeatBlock.MOD_ID + "-client");

	public static HUD hud;
	public static EditorScreen editorScreen;
	public static ImportScreen importScreen;

	private static KeyBinding keyTogglePlayback;

	@Override
	public void onInitializeClient() {
		initializeClient();
		registerClientEvents();
		LOGGER.info("BeatBlock 客户端已初始化 — 按 B 键切换时间轴播放");
	}

	private static void initializeClient() {
		ClientThreadExecutor.install(task -> {
			MinecraftClient client = MinecraftClient.getInstance();
			if (client != null) {
				client.execute(task);
			} else {
				task.run();
			}
		});
		BeatBlockClientDriver.install(BeatBlock::getContext);
		BuildLayerWorldStore.onProjectReady();
		com.beatblock.client.camera.TimelineCameraController.getInstance().bindContext(BeatBlock::getContext);

		hud = new HUD();
		editorScreen = new EditorScreen();
		importScreen = new ImportScreen();

		BeatBlock.openUICallback = () -> MinecraftClient.getInstance().setScreen(new BeatBlockUIScreen());
		com.beatblock.selection.preset.SelectionPresetStore.ensureLoaded();
	}

	private static void registerClientEvents() {
		WorldRenderEvents.END_MAIN.register(context -> {
			var consumers = context.consumers();
			var matrices = context.matrices();
			boolean exportingScene = VideoExportCoordinator.getInstance().isActive();
			if (!exportingScene) {
				BeatBlockSelectedBlocksRenderer.renderIfNeeded(matrices, consumers);
				BeatBlockSelectionRenderer.renderIfNeeded(matrices, consumers);
				BeatBlockHoverOutlineRenderer.renderIfNeeded(matrices, consumers);
				CameraPathWorldRenderer.renderIfNeeded(matrices, consumers);
			}
			BeatBlockAnimatedBlocksRenderer.render(matrices, consumers);
		});

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			BeatBlockClientDriver.onClientTick();
			BeatBlockSelectionBrushTick.onEndClientTick(client);
			BeatBlockLassoInteraction.onEndClientTick(client);
			VideoExportCoordinator.getInstance().onClientTick();
			BuildLayerWorldStore.onClientTick(client);
		});

		keyTogglePlayback = KeyBindingHelper.registerKeyBinding(new KeyBinding(
			"key.beatblock.toggle_playback",
			net.minecraft.client.util.InputUtil.Type.KEYSYM,
			GLFW.GLFW_KEY_B,
			KeyBinding.Category.create(Identifier.of(BeatBlock.MOD_ID, "misc"))
		));
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (keyTogglePlayback.wasPressed()) {
				BeatBlockClientDriver.togglePlayback();
			}
			com.beatblock.client.EditorWeatherIsolation.tick(client);
		});
		
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
			BeatBlockClientDriver.onWorldJoined();
			BuildLayerWorldStore.onWorldJoined(client);
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			com.beatblock.client.camera.TimelineCameraController.getInstance().onTimelineUiClosed();
			com.beatblock.client.camera.CameraRuntime.getInstance().endBeatBlockSession();
			com.beatblock.client.EditorWeatherIsolation.abandon();
			BeatBlockClientDriver.onWorldLeft();
			BuildLayerWorldStore.onWorldLeft(client);
		});
		ClientChunkEvents.CHUNK_LOAD.register((world, chunk) -> {
			BuildLayerWorldStore.onChunkLoaded(world, chunk);
			BeatBlockClientDriver.onWorldChunkLoaded(world);
		});

		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			LOGGER.info("BeatBlock client stopping: releasing timeline and audio background resources");
			com.beatblock.client.camera.TimelineCameraController.getInstance().onTimelineUiClosed();
			com.beatblock.client.camera.CameraRuntime.getInstance().endBeatBlockSession();
			BuildLayerWorldStore.flushNow(client);
			var ctx = BeatBlock.getContext();
			if (ctx.videoExportService() != null && ctx.videoExportService().isExporting()) {
				VideoExportCoordinator.getInstance().cancel();
			}
			ctx.close();
			LOGGER.info("BeatBlock client stopping: background resource cleanup complete");
		});
	}
}
