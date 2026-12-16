package com.beatblock.automap.spatial;

import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/**
 * AE.3.1 deterministic technical layouts: Line / Grid / Ring / Irregular.
 */
public final class Ae31SpatialFixtures {

	private Ae31SpatialFixtures() {}

	public static List<SpatialParticipant> line(int count, double spacing) {
		List<SpatialParticipant> out = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			out.add(SpatialParticipant.of("L" + i, new Vec3d(i * spacing, 64, 0)));
		}
		return out;
	}

	public static List<SpatialParticipant> grid(int cols, int rows, double spacing) {
		List<SpatialParticipant> out = new ArrayList<>(cols * rows);
		for (int x = 0; x < cols; x++) {
			for (int z = 0; z < rows; z++) {
				out.add(SpatialParticipant.of("G" + x + "_" + z,
					new Vec3d(x * spacing, 64, z * spacing)));
			}
		}
		return out;
	}

	public static List<SpatialParticipant> ring(int count, double radius) {
		List<SpatialParticipant> out = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			double a = (Math.PI * 2.0 * i) / count;
			out.add(SpatialParticipant.of("R" + i,
				new Vec3d(Math.cos(a) * radius, 64, Math.sin(a) * radius)));
		}
		return out;
	}

	/** Non-uniform X positions matching BB-399 diagram (0,1,2,5,8). */
	public static List<SpatialParticipant> irregular() {
		double[] xs = {0, 1, 2, 5, 8};
		List<SpatialParticipant> out = new ArrayList<>(xs.length);
		for (int i = 0; i < xs.length; i++) {
			out.add(SpatialParticipant.of("I" + i, new Vec3d(xs[i], 64, 0)));
		}
		return out;
	}
}
