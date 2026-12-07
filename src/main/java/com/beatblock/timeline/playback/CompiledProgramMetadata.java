package com.beatblock.timeline.playback;

/** Provenance used to identify, cache, and report a compiled performance program. */
public record CompiledProgramMetadata(
	int compilerVersion,
	String projectId,
	long sourceRevision,
	String sourceFingerprint,
	String presetCatalogFingerprint,
	CompileDependencyStamp dependencyStamp
) {
	public CompiledProgramMetadata {
		if (compilerVersion < 0) throw new IllegalArgumentException("compilerVersion must be non-negative");
		projectId = projectId != null ? projectId : "";
		sourceFingerprint = sourceFingerprint != null ? sourceFingerprint : "";
		presetCatalogFingerprint = presetCatalogFingerprint != null ? presetCatalogFingerprint : "";
		dependencyStamp = dependencyStamp != null ? dependencyStamp : CompileDependencyStamp.unknown();
	}

	/** Backward-compatible constructor without dependency stamp. */
	public CompiledProgramMetadata(
		int compilerVersion,
		String projectId,
		long sourceRevision,
		String sourceFingerprint,
		String presetCatalogFingerprint
	) {
		this(
			compilerVersion,
			projectId,
			sourceRevision,
			sourceFingerprint,
			presetCatalogFingerprint,
			new CompileDependencyStamp(
				projectId,
				sourceRevision,
				-1,
				-1,
				-1,
				-1,
				compilerVersion
			)
		);
	}

	public static CompiledProgramMetadata unknown() {
		return new CompiledProgramMetadata(0, "", -1, "", "", CompileDependencyStamp.unknown());
	}
}
