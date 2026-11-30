package com.beatblock.engine.layer;

import net.minecraft.registry.RegistryKey;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/** Immutable, user-reviewable scope for automatic hidden-layer world writes. */
public final class BuildLayerWorldWritePlan {

	public static final int MAX_BLOCKS = 100_000;
	public static final int MAX_CHUNKS = 1_024;

	public enum Rejection {
		NONE,
		TOO_MANY_BLOCKS,
		TOO_MANY_CHUNKS,
		OUTSIDE_ALLOWED_REGION
	}

	private final RegistryKey<World> dimension;
	private final List<BlockPos> positions;
	private final Set<BlockPos> positionSet;
	private final Set<ChunkPos> chunks;
	private final int layerCount;
	private final @Nullable BlockPos minimum;
	private final @Nullable BlockPos maximum;
	private final Rejection rejection;

	private BuildLayerWorldWritePlan(
		RegistryKey<World> dimension,
		List<BlockPos> positions,
		int layerCount,
		@Nullable BlockPos minimum,
		@Nullable BlockPos maximum,
		Rejection rejection
	) {
		this.dimension = dimension;
		this.positions = List.copyOf(positions);
		this.positionSet = Set.copyOf(this.positions);
		this.chunks = this.positions.stream()
			.map(pos -> new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4))
			.collect(LinkedHashSet::new, Set::add, Set::addAll);
		this.layerCount = Math.max(0, layerCount);
		this.minimum = minimum != null ? minimum.toImmutable() : null;
		this.maximum = maximum != null ? maximum.toImmutable() : null;
		this.rejection = rejection;
	}

	public static BuildLayerWorldWritePlan create(
		RegistryKey<World> dimension,
		@Nullable Collection<? extends BlockPos> candidates,
		int layerCount,
		int minimumY,
		int maximumY,
		@Nullable Predicate<BlockPos> withinAllowedRegion
	) {
		Objects.requireNonNull(dimension, "dimension");
		if (candidates == null || candidates.isEmpty()) {
			return new BuildLayerWorldWritePlan(dimension, List.of(), layerCount, null, null, Rejection.NONE);
		}
		LinkedHashSet<BlockPos> positions = new LinkedHashSet<>();
		Rejection rejection = Rejection.NONE;
		int minX = Integer.MAX_VALUE;
		int minY = Integer.MAX_VALUE;
		int minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int maxY = Integer.MIN_VALUE;
		int maxZ = Integer.MIN_VALUE;
		for (BlockPos candidate : candidates) {
			if (candidate == null) continue;
			BlockPos pos = candidate.toImmutable();
			if (pos.getY() < minimumY || pos.getY() > maximumY
				|| (withinAllowedRegion != null && !withinAllowedRegion.test(pos))) {
				rejection = Rejection.OUTSIDE_ALLOWED_REGION;
			}
			if (!positions.add(pos)) continue;
			if (positions.size() > MAX_BLOCKS) {
				rejection = Rejection.TOO_MANY_BLOCKS;
				break;
			}
			minX = Math.min(minX, pos.getX());
			minY = Math.min(minY, pos.getY());
			minZ = Math.min(minZ, pos.getZ());
			maxX = Math.max(maxX, pos.getX());
			maxY = Math.max(maxY, pos.getY());
			maxZ = Math.max(maxZ, pos.getZ());
		}
		BlockPos minimum = positions.isEmpty() ? null : new BlockPos(minX, minY, minZ).toImmutable();
		BlockPos maximum = positions.isEmpty() ? null : new BlockPos(maxX, maxY, maxZ).toImmutable();
		BuildLayerWorldWritePlan plan = new BuildLayerWorldWritePlan(
			dimension, List.copyOf(positions), layerCount, minimum, maximum, rejection);
		if (rejection == Rejection.NONE && plan.chunks.size() > MAX_CHUNKS) {
			return new BuildLayerWorldWritePlan(
				dimension, plan.positions, layerCount, minimum, maximum, Rejection.TOO_MANY_CHUNKS);
		}
		return plan;
	}

	public RegistryKey<World> dimension() {
		return dimension;
	}

	public List<BlockPos> positions() {
		return positions;
	}

	public int blockCount() {
		return positions.size();
	}

	public int chunkCount() {
		return chunks.size();
	}

	public int layerCount() {
		return layerCount;
	}

	public @Nullable BlockPos minimum() {
		return minimum != null ? minimum.toImmutable() : null;
	}

	public @Nullable BlockPos maximum() {
		return maximum != null ? maximum.toImmutable() : null;
	}

	public Rejection rejection() {
		return rejection;
	}

	public boolean isEmpty() {
		return positions.isEmpty();
	}

	public boolean canConfirm() {
		return !isEmpty() && rejection == Rejection.NONE;
	}

	public boolean sameScope(BuildLayerWorldWritePlan other) {
		return other != null
			&& dimension.equals(other.dimension)
			&& positionSet.equals(other.positionSet);
	}
}
