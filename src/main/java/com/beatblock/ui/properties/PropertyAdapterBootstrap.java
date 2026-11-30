package com.beatblock.ui.properties;

import com.beatblock.ui.properties.adapters.AnimationEventPropertyAdapter;
import com.beatblock.ui.properties.adapters.AudioClipPropertyAdapter;
import com.beatblock.ui.properties.adapters.BuildLayerClipPropertyAdapter;
import com.beatblock.ui.properties.adapters.CameraPropertyAdapter;
import com.beatblock.ui.properties.adapters.GlobalEventPropertyAdapter;

public final class PropertyAdapterBootstrap {

	private static final Object INITIALIZATION_LOCK = new Object();
	private static boolean initialized;

	private PropertyAdapterBootstrap() {
	}

	public static void initialize() {
		synchronized (INITIALIZATION_LOCK) {
			if (initialized) {
				return;
			}
			PropertyAdapterRegistry.clear();
			PropertyAdapterRegistry.registerAdapter(new AnimationEventPropertyAdapter());
			PropertyAdapterRegistry.registerAdapter(new CameraPropertyAdapter());
			PropertyAdapterRegistry.registerAdapter(new GlobalEventPropertyAdapter());
			PropertyAdapterRegistry.registerAdapter(new BuildLayerClipPropertyAdapter());
			PropertyAdapterRegistry.registerAdapter(new AudioClipPropertyAdapter());
			initialized = true;
		}
	}

	static void resetForTests() {
		synchronized (INITIALIZATION_LOCK) {
			initialized = false;
			PropertyAdapterRegistry.clear();
		}
	}
}
