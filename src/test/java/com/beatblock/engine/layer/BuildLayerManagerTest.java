package com.beatblock.engine.layer;

import com.beatblock.engine.RuntimeStageObject;
import com.beatblock.engine.StageObjectSystem;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildLayerManagerTest {

	private StageObjectSystem stageObjectSystem;
	private BuildLayerManager manager;

	@BeforeEach
	void setUp() {
		stageObjectSystem = new StageObjectSystem();
		manager = new BuildLayerManager(stageObjectSystem);
	}

	@Test
	void registerRestoredClaimsBlocksForLookup() {
		BlockPos shared = new BlockPos(0, 64, 0);
		BlockPos unique = new BlockPos(1, 64, 0);
		RuntimeStageObject layerOne = StageObjectSystem.fromBlocks("s1", "L1", List.of(shared, unique));
		manager.registerRestored(new BuildLayer(
			"layer-1", "Layer 1", layerOne, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));

		assertTrue(manager.isBlockClaimed(shared));
		assertTrue(manager.isBlockClaimed(unique));
		assertFalse(manager.isBlockClaimed(new BlockPos(9, 64, 0)));
		assertNotNull(manager.getLayerOwningBlock(shared));
		assertEquals("layer-1", manager.getLayerOwningBlock(shared).getId());
	}

	@Test
	void countClaimedBlocksAndFilterUnclaimed() {
		BlockPos claimed = new BlockPos(0, 64, 0);
		BlockPos free = new BlockPos(2, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "L1", List.of(claimed));
		manager.registerRestored(new BuildLayer(
			"layer-1", "Layer 1", stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));

		List<BlockPos> candidates = List.of(claimed, free, new BlockPos(3, 64, 0));
		assertEquals(1, manager.countClaimedBlocks(candidates));
		assertEquals(List.of(free, new BlockPos(3, 64, 0)), manager.filterUnclaimedBlocks(candidates));
	}

	@Test
	void overlappingRegistrationRefusesBlockConflict() {
		BlockPos pos = new BlockPos(0, 64, 0);
		RuntimeStageObject first = StageObjectSystem.fromBlocks("s1", "First", List.of(pos));
		RuntimeStageObject second = StageObjectSystem.fromBlocks("s2", "Second", List.of(pos));
		assertTrue(manager.registerRestored(new BuildLayer(
			"layer-a", "A", first, LayerVisibilityState.FREE_VISIBLE, Map.of(), null)));
		assertFalse(manager.registerRestored(new BuildLayer(
			"layer-b", "B", second, LayerVisibilityState.FREE_VISIBLE, Map.of(), null)));

		assertEquals("layer-a", manager.getLayerOwningBlock(pos).getId());
		assertNull(manager.get("layer-b"));
	}

	@Test
	void isNameTakenIgnoresExcludedLayerId() {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "Stage", List.of(new BlockPos(0, 64, 0)));
		manager.registerRestored(new BuildLayer(
			"layer-1", "Build A", stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null));

		assertTrue(manager.isNameTaken("Build A", null));
		assertFalse(manager.isNameTaken("Build A", "layer-1"));
		assertTrue(manager.isNameTaken("build a", null));
	}

	@Test
	void getByClipIdFindsBoundLayer() {
		BlockPos pos = new BlockPos(0, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "Stage", List.of(pos));
		manager.registerRestored(new BuildLayer(
			"layer-1", "Layer", stage, LayerVisibilityState.BOUND_TO_TRACK, Map.of(), "clip-99"));

		assertNull(manager.getByClipId(null));
		assertNull(manager.getByClipId("missing"));
		assertNotNull(manager.getByClipId("clip-99"));
		assertEquals("layer-1", manager.getByClipId("clip-99").getId());
	}

	@Test
	void createFromSelectionCreatesHiddenLayer() {
		BlockPos first = new BlockPos(10, 64, 0);
		BuildLayer layer = manager.createFromSelection("Tower", List.of(first));
		assertEquals(LayerVisibilityState.FREE_HIDDEN, layer.getState());
	}

	@Test
	void createFromSelectionAssignsUniqueNamesForDuplicates() {
		BlockPos first = new BlockPos(10, 64, 0);
		BlockPos second = new BlockPos(11, 64, 0);
		BuildLayer layerOne = manager.createFromSelection("Tower", List.of(first));
		BuildLayer layerTwo = manager.createFromSelection("Tower", List.of(second));

		assertEquals("Tower", layerOne.getName());
		assertEquals("Tower_2", layerTwo.getName());
		assertTrue(manager.isBlockClaimed(first));
		assertTrue(manager.isBlockClaimed(second));
	}

	@Test
	void hideAndShowLayerReturnFalseWithoutWorld() {
		BlockPos pos = new BlockPos(0, 64, 0);
		RuntimeStageObject stage = StageObjectSystem.fromBlocks("s1", "Stage", List.of(pos));
		BuildLayer layer = new BuildLayer(
			"layer-vis", "Stage", stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null);
		manager.registerRestored(layer);

		assertFalse(manager.hideLayer(layer, null));
		assertEquals(LayerVisibilityState.FREE_VISIBLE, layer.getState());
		assertFalse(manager.showLayer(layer, null));
	}

	@Test
	void regroupingRemovesEmptyPreviousGroup() {
		BuildLayer first = restoredLayer("first", 0);
		BuildLayer second = restoredLayer("second", 1);
		BuildLayer third = restoredLayer("third", 2);
		BuildLayerGroup oldGroup = manager.createGroup("Old", List.of(first.getId(), second.getId()));

		BuildLayerGroup replacement = manager.createGroup("New", List.of(first.getId(), second.getId()));

		assertNotNull(replacement);
		assertNull(manager.getGroup(oldGroup.getId()));
		assertEquals(replacement.getId(), first.getGroupId());
		assertNull(third.getGroupId());
	}

	@Test
	void mergingWholeGroupKeepsValidGroupMembership() {
		BuildLayer first = restoredLayer("first", 0);
		BuildLayer second = restoredLayer("second", 1);
		BuildLayerGroup group = manager.createGroup("Group", List.of(first.getId(), second.getId()));

		BuildLayer merged = manager.mergeLayers(List.of(first.getId(), second.getId()), "Merged");

		assertNotNull(merged);
		assertNotNull(manager.getGroup(group.getId()));
		assertEquals(group.getId(), merged.getGroupId());
		assertEquals(List.of(merged), manager.getLayersInGroup(group.getId()));
	}

	@Test
	void groupingDeduplicatesRepeatedLayerIds() {
		BuildLayer layer = restoredLayer("only", 0);
		BuildLayerGroup group = manager.createGroup("Valid", List.of(layer.getId(), layer.getId()));
		assertNotNull(group);
		assertEquals(List.of(layer), manager.getLayersInGroup(group.getId()));
	}

	@Test
	void standaloneSelectionMergesIntoAnimationTargets() {
		BlockPos soloPos = new BlockPos(5, 64, 5);
		BlockPos layerPos = new BlockPos(6, 64, 6);
		RuntimeStageObject solo = StageObjectSystem.fromBlocks("solo", "Solo", List.of(soloPos));
		stageObjectSystem.register(solo);
		BuildLayer layer = manager.createFromSelection("Layer", List.of(layerPos));

		manager.selectStandaloneStageObject("solo", false, false, List.of("solo"));
		assertEquals(List.of("solo"), manager.getSelectedStageObjectIds());

		manager.selectLayer(layer.getId(), false, false, List.of(layer.getId()));
		assertEquals(List.of(layer.getStageObjectId()), manager.getSelectedStageObjectIds());
		assertTrue(manager.getSelectedStandaloneStageObjectIds().isEmpty());

		manager.selectStandaloneStageObject("solo", true, false, List.of("solo"));
		assertEquals(2, manager.getSelectedStageObjectIds().size());
		assertTrue(manager.getSelectedStageObjectIds().contains("solo"));
		assertTrue(manager.getSelectedStageObjectIds().contains(layer.getStageObjectId()));
	}

	@Test
	void attachBuildRevealWrapsStandaloneStageObject() {
		RuntimeStageObject solo = StageObjectSystem.fromSelectionSnapshot(
			"solo", "Solo", List.of(new BlockPos(4, 64, 4)), com.beatblock.engine.GroupSortingStrategy.SEQUENTIAL, 0.0);
		stageObjectSystem.register(solo);

		BuildLayer attached = manager.attachBuildReveal(solo, "Reveal Layer");
		assertNotNull(attached);
		assertEquals("solo", attached.getStageObjectId());
		assertEquals(LayerVisibilityState.FREE_HIDDEN, attached.getState());
		assertNotNull(manager.findLayerOwningStageObject("solo"));
		assertNull(manager.attachBuildReveal(solo, "Again"));
	}

	@Test
	void attachBuildRevealRefusesPartialOverlapWithoutStealingClaims() {
		BuildLayer owner = restoredLayer("owner", 1);
		BlockPos claimed = new BlockPos(1, 64, 0);
		BlockPos free = new BlockPos(9, 64, 9);
		assertEquals(owner.getId(), manager.getLayerOwningBlock(claimed).getId());

		RuntimeStageObject overlapping = StageObjectSystem.fromSelectionSnapshot(
			"overlap", "Overlap", List.of(claimed, free),
			com.beatblock.engine.GroupSortingStrategy.SEQUENTIAL, 0.0);
		stageObjectSystem.register(overlapping);

		assertNull(manager.attachBuildReveal(overlapping, "Steal"));
		assertEquals(owner.getId(), manager.getLayerOwningBlock(claimed).getId());
		assertFalse(manager.isBlockClaimed(free));
		assertNull(manager.findLayerOwningStageObject("overlap"));
	}

	private BuildLayer restoredLayer(String id, int x) {
		RuntimeStageObject stage = StageObjectSystem.fromBlocks(
			"stage-" + id, id, List.of(new BlockPos(x, 64, 0)));
		BuildLayer layer = new BuildLayer(
			id, id, stage, LayerVisibilityState.FREE_VISIBLE, Map.of(), null);
		manager.registerRestored(layer);
		return layer;
	}
}
