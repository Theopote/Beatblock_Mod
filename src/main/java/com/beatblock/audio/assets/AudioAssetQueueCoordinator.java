package com.beatblock.audio.assets;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Manages analysis queue tickets and ordering for {@link AudioAsset} collections.
 */
final class AudioAssetQueueCoordinator {

	private long nextQueueTicket = 1L;

	long allocateTicket() {
		return nextQueueTicket++;
	}

	int getQueuePosition(List<AudioAsset> assets, @Nullable String assetId) {
		if (assetId == null || assetId.isBlank()) return -1;
		AudioAsset target = findById(assets, assetId);
		if (target == null || target.getStatus() != AudioAssetStatus.QUEUED) return -1;
		long targetTicket = target.getQueueTicket();
		if (targetTicket < 0) return -1;

		int position = 1;
		for (AudioAsset asset : assets) {
			if (asset == target || asset.getStatus() != AudioAssetStatus.QUEUED) continue;
			long ticket = asset.getQueueTicket();
			if (ticket >= 0 && ticket < targetTicket) {
				position++;
			}
		}
		return position;
	}

	int getQueuedCount(List<AudioAsset> assets) {
		int count = 0;
		for (AudioAsset asset : assets) {
			if (asset.getStatus() == AudioAssetStatus.QUEUED) count++;
		}
		return count;
	}

	boolean canMoveQueueUp(List<AudioAsset> assets, @Nullable String assetId) {
		return getQueuePosition(assets, assetId) > 1;
	}

	boolean canMoveQueueDown(List<AudioAsset> assets, @Nullable String assetId) {
		int pos = getQueuePosition(assets, assetId);
		return pos > 0 && pos < getQueuedCount(assets);
	}

	void moveQueueUp(List<AudioAsset> assets, @Nullable String assetId) {
		moveQueueBy(assets, assetId, -1);
	}

	void moveQueueDown(List<AudioAsset> assets, @Nullable String assetId) {
		moveQueueBy(assets, assetId, 1);
	}

	void moveQueueBefore(List<AudioAsset> assets, @Nullable String movingAssetId, @Nullable String targetAssetId) {
		if (movingAssetId == null || targetAssetId == null) return;
		if (movingAssetId.isBlank() || targetAssetId.isBlank()) return;
		if (movingAssetId.equals(targetAssetId)) return;

		List<AudioAsset> queued = getQueuedAssetsSorted(assets);
		int movingIdx = -1;
		int targetIdx = -1;
		for (int i = 0; i < queued.size(); i++) {
			String id = queued.get(i).getId();
			if (movingAssetId.equals(id)) movingIdx = i;
			if (targetAssetId.equals(id)) targetIdx = i;
		}
		if (movingIdx < 0 || targetIdx < 0 || movingIdx == targetIdx) return;

		AudioAsset moving = queued.remove(movingIdx);
		if (movingIdx < targetIdx) {
			targetIdx--;
		}
		queued.add(targetIdx, moving);
		reassignTickets(queued);
	}

	private void moveQueueBy(List<AudioAsset> assets, @Nullable String assetId, int delta) {
		if (assetId == null || assetId.isBlank() || delta == 0) return;
		List<AudioAsset> queued = getQueuedAssetsSorted(assets);
		int idx = -1;
		for (int i = 0; i < queued.size(); i++) {
			if (assetId.equals(queued.get(i).getId())) {
				idx = i;
				break;
			}
		}
		if (idx < 0) return;
		int newIdx = idx + delta;
		if (newIdx < 0 || newIdx >= queued.size()) return;

		AudioAsset a = queued.get(idx);
		AudioAsset b = queued.get(newIdx);
		long t = a.getQueueTicket();
		a.setQueueTicket(b.getQueueTicket());
		b.setQueueTicket(t);
		reassignTickets(getQueuedAssetsSorted(assets));
	}

	private List<AudioAsset> getQueuedAssetsSorted(List<AudioAsset> assets) {
		List<AudioAsset> queued = new ArrayList<>();
		for (AudioAsset asset : assets) {
			if (asset.getStatus() == AudioAssetStatus.QUEUED && asset.getQueueTicket() >= 0) {
				queued.add(asset);
			}
		}
		queued.sort(Comparator.comparingLong(AudioAsset::getQueueTicket));
		return queued;
	}

	private void reassignTickets(List<AudioAsset> queued) {
		long t = 1L;
		for (AudioAsset asset : queued) {
			asset.setQueueTicket(t++);
		}
		nextQueueTicket = t;
	}

	private static @Nullable AudioAsset findById(List<AudioAsset> assets, String id) {
		for (AudioAsset asset : assets) {
			if (id.equals(asset.getId())) return asset;
		}
		return null;
	}
}
