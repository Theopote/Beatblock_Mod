package com.beatblock.client.layer;

import com.beatblock.BeatBlock;
import com.beatblock.client.BeatBlockClientDriver;
import com.beatblock.engine.BlockAnimationEngine;
import com.beatblock.engine.layer.BuildLayer;
import com.beatblock.engine.layer.BuildLayerBindingSupport;
import com.beatblock.engine.layer.BuildLayerGroup;
import com.beatblock.engine.layer.BuildLayerManager;
import com.beatblock.engine.layer.BuildLayerWorldPersistence;
import com.beatblock.runtime.BeatBlockContext;
import com.beatblock.timeline.Timeline;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 将建造图层自动保存到当前世界存档（{@code <save>/beatblock/layers/<dimension>.json}）。
 * <p>
 * 单人/本地集成服务端下写入世界目录；切换维度时分别加载对应文件。
 */
public final class BuildLayerWorldStore {

	private static final Logger LOGGER = LoggerFactory.getLogger(BuildLayerWorldStore.class);
	private static final long SAVE_DEBOUNCE_MS = 1_500L;
	private static final long LAYER_RETRY_INTERVAL_MS = 250L;

	private static @org.jspecify.annotations.Nullable RegistryKey<World> activeDimension;
	private static volatile int lastSavedHash = Integer.MIN_VALUE;
	private static final AtomicLong lastChangeAtMs = new AtomicLong();
	private static final AtomicLong lastLayerRetryAtMs = new AtomicLong();
	private static final AtomicBoolean dirty = new AtomicBoolean();
	private static volatile boolean projectReady;

	private BuildLayerWorldStore() {
	}

	public static void onWorldJoined(MinecraftClient client) {
		if (client == null || client.world == null) {
			return;
		}
		loadForWorld(client, client.world);
	}

	public static void onProjectReady() {
		projectReady = true;
		MinecraftClient client = MinecraftClient.getInstance();
		if (client == null || client.world == null) return;
		BuildLayerManager manager = layerManager();
		if (manager != null) {
			reconcileLoadedBindings(manager);
		}
	}

	public static void onProjectSwitchStarted() {
		projectReady = false;
	}

		public static void onWorldLeft(MinecraftClient client) {
			flushNow(client);
			BuildLayerManager manager = layerManager();
			if (manager != null) {
				// Driver.releaseWorldSession already quarantines unresolved journals (BB-053).
				// Do not discard OriginalState here — only purge layer UI registry.
				manager.purgeAllLayers();
			}
			activeDimension = null;
			lastSavedHash = Integer.MIN_VALUE;
			dirty.set(false);
		}

	public static void onClientTick(MinecraftClient client) {
		if (client == null || client.world == null) {
			return;
		}
		RegistryKey<World> dimension = client.world.getRegistryKey();
		if (activeDimension != null && !activeDimension.equals(dimension)) {
			BuildLayerManager manager = layerManager();
			if (manager != null) {
				saveForDimension(client, activeDimension, manager);
			}
			loadForWorld(client, client.world);
			return;
		}
		BuildLayerManager manager = layerManager();
		if (manager == null) {
			return;
		}
		long now = System.currentTimeMillis();
		long previousRetryAtMs = lastLayerRetryAtMs.get();
		if (manager.needsLayerWorldRetry()
			&& !BeatBlockClientDriver.blocksPerformanceMutationRetryForTests()
			&& now - previousRetryAtMs >= LAYER_RETRY_INTERVAL_MS
			&& lastLayerRetryAtMs.compareAndSet(previousRetryAtMs, now)) {
			manager.retryLayerWorldMutations(client.world);
		}
		int hash = hashManager(manager);
		if (hash != lastSavedHash) {
			markDirty(now);
		}
		if (dirty.get() && now - lastChangeAtMs.get() >= SAVE_DEBOUNCE_MS) {
			saveForWorld(client, client.world, manager);
		}
	}

	public static void onChunkLoaded(World world, WorldChunk chunk) {
		if (world == null || chunk == null || activeDimension == null
			|| !activeDimension.equals(world.getRegistryKey())) {
			return;
		}
		BuildLayerManager manager = layerManager();
		if (manager != null) {
			if (manager.captureHiddenLayerStatesForChunk(world, chunk.getPos().x, chunk.getPos().z)) {
				markDirty();
			}
			// Global restore owns world mutation retries — do not re-hide during RESTORING/FAILED (BB-072).
			if (!BeatBlockClientDriver.blocksPerformanceMutationRetryForTests()) {
				manager.retryLayerWorldMutations(world);
				lastLayerRetryAtMs.set(System.currentTimeMillis());
			}
			manager.applyPersistedWorldStateForChunk(world, chunk.getPos().x, chunk.getPos().z);
		}
	}

	public static void flushNow(@Nullable MinecraftClient client) {
		if (client == null || activeDimension == null) {
			return;
		}
		BuildLayerManager manager = layerManager();
		if (manager == null) {
			return;
		}
		saveForDimension(client, activeDimension, manager);
	}

	private static void markDirty() {
		markDirty(System.currentTimeMillis());
	}

	private static void markDirty(long now) {
		lastChangeAtMs.set(now);
		dirty.set(true);
	}

	private static void loadForWorld(MinecraftClient client, World world) {
		BuildLayerManager manager = layerManager();
		if (manager == null || world == null) {
			return;
		}
		Path worldRoot = resolveWorldRoot(client);
		if (worldRoot == null) {
			manager.purgeAllLayers();
			activeDimension = world.getRegistryKey();
			lastSavedHash = hashManager(manager);
			dirty.set(false);
			return;
		}
		Path file = BuildLayerWorldPersistence.layerFileForDimension(worldRoot, world.getRegistryKey());
		try {
			if (BuildLayerWorldPersistence.load(file, manager)) {
				LOGGER.info("BeatBlock: loaded build layers from {}", file);
			} else {
				manager.purgeAllLayers();
				LOGGER.debug("BeatBlock: no saved build layers at {}", file);
			}
			if (projectReady) {
				reconcileLoadedBindings(manager);
			}
		} catch (IOException e) {
			LOGGER.warn("BeatBlock: failed to load build layers from {}: {}", file, e.getMessage());
			manager.purgeAllLayers();
		}
		activeDimension = world.getRegistryKey();
		lastSavedHash = hashManager(manager);
		dirty.set(false);
	}

	private static void saveForWorld(MinecraftClient client, World world, BuildLayerManager manager) {
		if (world == null || manager == null) {
			return;
		}
		saveForDimension(client, world.getRegistryKey(), manager);
	}

	private static void saveForDimension(
		MinecraftClient client,
		RegistryKey<World> dimension,
		BuildLayerManager manager
	) {
		Path worldRoot = resolveWorldRoot(client);
		if (worldRoot == null || dimension == null || manager == null) {
			return;
		}
		Path file = BuildLayerWorldPersistence.layerFileForDimension(worldRoot, dimension);
		try {
			BuildLayerWorldPersistence.save(file, dimension, manager);
			lastSavedHash = hashManager(manager);
			dirty.set(false);
			LOGGER.debug("BeatBlock: saved build layers to {}", file);
		} catch (IOException e) {
			LOGGER.warn("BeatBlock: failed to save build layers to {}: {}", file, e.getMessage());
		}
	}

	private static @Nullable BuildLayerManager layerManager() {
		try {
			BeatBlockContext ctx = BeatBlock.getContext();
			return ctx.buildLayerManager();
		} catch (IllegalStateException ignored) {
			return null;
		}
	}

	private static void reconcileLoadedBindings(BuildLayerManager manager) {
		Timeline timeline = null;
		try {
			var ctx = BeatBlock.getContext();
			timeline = ctx.timeline();
		} catch (IllegalStateException ignored) {
			// mod context not initialized yet
		}
		int adjusted = BuildLayerBindingSupport.reconcileBindings(manager, timeline, projectReady);
		if (adjusted > 0) {
			LOGGER.info("BeatBlock: reconciled {} dangling build-layer binding(s) after world load", adjusted);
		}
	}

	/** Same-process archive identity for journal ownership (Phase 0.3.4). */
	public static com.beatblock.client.WorldArchiveId currentArchiveId(@Nullable MinecraftClient client) {
		return com.beatblock.client.WorldArchiveId.ofSaveRoot(resolveWorldRootNullable(client));
	}

	private static @Nullable Path resolveWorldRootNullable(@Nullable MinecraftClient client) {
		if (client == null) {
			return null;
		}
		return resolveWorldRoot(client);
	}

	private static @Nullable Path resolveWorldRoot(MinecraftClient client) {
		MinecraftServer server = client.getServer();
		if (server == null) {
			return null;
		}
		return server.getSavePath(WorldSavePath.ROOT);
	}

	private static int hashManager(BuildLayerManager manager) {
		int hash = 1;
		for (BuildLayerGroup group : manager.getAllGroups()) {
			hash = 31 * hash + group.getId().hashCode();
			hash = 31 * hash + group.getName().hashCode();
			hash = 31 * hash + group.getColorArgb();
		}
		for (BuildLayer layer : manager.getAll()) {
			hash = 31 * hash + layer.getId().hashCode();
			hash = 31 * hash + layer.getName().hashCode();
			hash = 31 * hash + layer.getState().hashCode();
			hash = 31 * hash + layer.getColorArgb();
			hash = 31 * hash + Objects.hashCode(layer.getGroupId());
			hash = 31 * hash + Objects.hashCode(layer.getBoundClipId());
			hash = 31 * hash + layer.getStageObject().getBlocks().size();
		}
		return hash;
	}

	static void resetForTests() {
		activeDimension = null;
		lastSavedHash = Integer.MIN_VALUE;
		lastChangeAtMs.set(0L);
		lastLayerRetryAtMs.set(0L);
		dirty.set(false);
		projectReady = false;
	}
}
