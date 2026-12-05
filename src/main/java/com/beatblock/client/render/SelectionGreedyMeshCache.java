package com.beatblock.client.render;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java cached greedy voxel mesher for block selections.
 * <p>
 * Eliminates per-frame {@code boolean[][]} slice allocation &amp; greedy recomputation when
 * the selection is unchanged, and guards against OOM on sparse wide-bounding-box selections
 * by falling back to direct exposed-face 1x1 quads when a slice plane exceeds {@link #MAX_SLICE_CELLS}.
 */
public final class SelectionGreedyMeshCache {

	/** Maximum 2D slice cell count (512 x 512) before falling back to sparse direct-face emission. */
	public static final long MAX_SLICE_CELLS = 262_144L;

	public record MergedQuad(
		Direction face,
		int plane,
		int u0,
		int v0,
		int u1,
		int v1
	) {}

	private record Fingerprint(
		int size,
		long xorHash,
		long sumHash,
		int minX,
		int minY,
		int minZ,
		int maxX,
		int maxY,
		int maxZ
	) {}

	private static final Object CACHE_LOCK = new Object();
	private static @org.jspecify.annotations.Nullable Fingerprint cachedFingerprint;
	private static List<MergedQuad> cachedQuads = List.of();
	private static long cacheHits;
	private static long cacheMisses;

	private SelectionGreedyMeshCache() {}

	public static List<MergedQuad> getOrBuild(Set<BlockPos> selected) {
		if (selected == null || selected.isEmpty()) {
			return List.of();
		}
		Fingerprint fp = fingerprint(selected);
		synchronized (CACHE_LOCK) {
			if (fp.equals(cachedFingerprint)) {
				cacheHits++;
				return cachedQuads;
			}
		}
		List<MergedQuad> built = buildMesh(selected, fp);
		synchronized (CACHE_LOCK) {
			cachedFingerprint = fp;
			cachedQuads = built;
			cacheMisses++;
		}
		return built;
	}

	public static void invalidate() {
		synchronized (CACHE_LOCK) {
			cachedFingerprint = null;
			cachedQuads = List.of();
			cacheHits = 0L;
			cacheMisses = 0L;
		}
	}

	static long cacheHits() {
		synchronized (CACHE_LOCK) {
			return cacheHits;
		}
	}

	static long cacheMisses() {
		synchronized (CACHE_LOCK) {
			return cacheMisses;
		}
	}

	private static Fingerprint fingerprint(Set<BlockPos> selected) {
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
		long xorHash = 0L;
		long sumHash = 0L;
		for (BlockPos p : selected) {
			int x = p.getX(), y = p.getY(), z = p.getZ();
			if (x < minX) minX = x;
			if (y < minY) minY = y;
			if (z < minZ) minZ = z;
			if (x > maxX) maxX = x;
			if (y > maxY) maxY = y;
			if (z > maxZ) maxZ = z;
			long key = p.asLong();
			long mixed = key ^ (key >>> 33);
			mixed *= 0xff51afd7ed558ccdL;
			xorHash ^= mixed;
			sumHash += mixed;
		}
		return new Fingerprint(selected.size(), xorHash, sumHash, minX, minY, minZ, maxX, maxY, maxZ);
	}

	private static List<MergedQuad> buildMesh(Set<BlockPos> selected, Fingerprint fp) {
		long sx = (long) fp.maxX() - fp.minX() + 1L;
		long sy = (long) fp.maxY() - fp.minY() + 1L;
		long sz = (long) fp.maxZ() - fp.minZ() + 1L;

		if (sx * sz > MAX_SLICE_CELLS || sz * sy > MAX_SLICE_CELLS || sx * sy > MAX_SLICE_CELLS) {
			return buildSparseExposedQuads(selected);
		}

		int wX = (int) sx;
		int wY = (int) sy;
		int wZ = (int) sz;

		Map<Integer, boolean[][]> up = new HashMap<>();
		Map<Integer, boolean[][]> down = new HashMap<>();
		Map<Integer, boolean[][]> east = new HashMap<>();
		Map<Integer, boolean[][]> west = new HashMap<>();
		Map<Integer, boolean[][]> south = new HashMap<>();
		Map<Integer, boolean[][]> north = new HashMap<>();

		for (BlockPos p : selected) {
			int x = p.getX(), y = p.getY(), z = p.getZ();
			int ix = x - fp.minX(), iy = y - fp.minY(), iz = z - fp.minZ();
			if (!selected.contains(p.offset(Direction.UP))) {
				mark(up, y + 1, ix, iz, wX, wZ);
			}
			if (!selected.contains(p.offset(Direction.DOWN))) {
				mark(down, y, ix, iz, wX, wZ);
			}
			if (!selected.contains(p.offset(Direction.EAST))) {
				mark(east, x + 1, iz, iy, wZ, wY);
			}
			if (!selected.contains(p.offset(Direction.WEST))) {
				mark(west, x, iz, iy, wZ, wY);
			}
			if (!selected.contains(p.offset(Direction.SOUTH))) {
				mark(south, z + 1, ix, iy, wX, wY);
			}
			if (!selected.contains(p.offset(Direction.NORTH))) {
				mark(north, z, ix, iy, wX, wY);
			}
		}

		List<MergedQuad> out = new ArrayList<>();
		mergeSlices(up, Direction.UP, fp.minX(), fp.minZ(), out);
		mergeSlices(down, Direction.DOWN, fp.minX(), fp.minZ(), out);
		mergeSlices(east, Direction.EAST, fp.minZ(), fp.minY(), out);
		mergeSlices(west, Direction.WEST, fp.minZ(), fp.minY(), out);
		mergeSlices(south, Direction.SOUTH, fp.minX(), fp.minY(), out);
		mergeSlices(north, Direction.NORTH, fp.minX(), fp.minY(), out);
		return List.copyOf(out);
	}

	private static List<MergedQuad> buildSparseExposedQuads(Set<BlockPos> selected) {
		List<MergedQuad> out = new ArrayList<>(selected.size() * 2);
		for (BlockPos p : selected) {
			int x = p.getX(), y = p.getY(), z = p.getZ();
			if (!selected.contains(p.offset(Direction.UP))) {
				out.add(new MergedQuad(Direction.UP, y + 1, x, z, x + 1, z + 1));
			}
			if (!selected.contains(p.offset(Direction.DOWN))) {
				out.add(new MergedQuad(Direction.DOWN, y, x, z, x + 1, z + 1));
			}
			if (!selected.contains(p.offset(Direction.EAST))) {
				out.add(new MergedQuad(Direction.EAST, x + 1, z, y, z + 1, y + 1));
			}
			if (!selected.contains(p.offset(Direction.WEST))) {
				out.add(new MergedQuad(Direction.WEST, x, z, y, z + 1, y + 1));
			}
			if (!selected.contains(p.offset(Direction.SOUTH))) {
				out.add(new MergedQuad(Direction.SOUTH, z + 1, x, y, x + 1, y + 1));
			}
			if (!selected.contains(p.offset(Direction.NORTH))) {
				out.add(new MergedQuad(Direction.NORTH, z, x, y, x + 1, y + 1));
			}
		}
		return List.copyOf(out);
	}

	private static void mark(Map<Integer, boolean[][]> map, int key, int u, int v, int w, int h) {
		boolean[][] m = map.computeIfAbsent(key, k -> new boolean[w][h]);
		m[u][v] = true;
	}

	private static void mergeSlices(
		Map<Integer, boolean[][]> slices,
		Direction face,
		int baseU,
		int baseV,
		List<MergedQuad> out
	) {
		for (Map.Entry<Integer, boolean[][]> e : slices.entrySet()) {
			int plane = e.getKey();
			boolean[][] mask = e.getValue();
			int w = mask.length;
			int h = mask[0].length;
			boolean[][] used = new boolean[w][h];
			for (int j = 0; j < h; j++) {
				for (int i = 0; i < w; i++) {
					if (!mask[i][j] || used[i][j]) {
						continue;
					}
					int rw = 0;
					while (i + rw < w && mask[i + rw][j] && !used[i + rw][j]) {
						rw++;
					}
					int rh = 1;
					boolean grow = true;
					while (grow && j + rh < h) {
						for (int k = 0; k < rw; k++) {
							if (!mask[i + k][j + rh] || used[i + k][j + rh]) {
								grow = false;
								break;
							}
						}
						if (grow) {
							rh++;
						}
					}
					for (int jj = j; jj < j + rh; jj++) {
						for (int ii = i; ii < i + rw; ii++) {
							used[ii][jj] = true;
						}
					}
					out.add(new MergedQuad(face, plane, baseU + i, baseV + j, baseU + i + rw, baseV + j + rh));
				}
			}
		}
	}
}
