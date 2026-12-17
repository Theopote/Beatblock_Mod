package com.beatblock.automap.spatial;

import com.beatblock.automap.choreography.MotifAxis;
import org.jspecify.annotations.Nullable;

	/** Linear projection axis for BY_DISTANCE / LINEAR (maps MotifAxis). */
	public enum MotifAxisKind {
		X,
		Y,
		Z,
		RADIAL;
	
		public static MotifAxisKind fromMotifAxis(@Nullable MotifAxis axis) {
			if (axis == null) return X;
			return switch (axis) {
				case X -> X;
				case Y -> Y;
				case Z -> Z;
				case RADIAL -> RADIAL;
			};
		}
	
		public MotifAxis toMotifAxis() {
			return switch (this) {
				case X -> MotifAxis.X;
				case Y -> MotifAxis.Y;
				case Z -> MotifAxis.Z;
				case RADIAL -> MotifAxis.RADIAL;
			};
		}
	}
