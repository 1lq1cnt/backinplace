package com.oleg.backinplace.gametest;

import com.mojang.authlib.GameProfile;
import com.oleg.backinplace.SlotMemoryData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Holder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public class BackinplaceGameTest {
	@GameTest
	public void restoresHotbarArmorOffhandAndDisplacesTrash(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		UUID playerId = UUID.randomUUID();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));

		Player beforeDeath = createTestPlayer(level, playerId, pos);
		beforeDeath.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
		beforeDeath.getInventory().setItem(1, new ItemStack(Items.DIAMOND_PICKAXE));
		beforeDeath.getInventory().setItem(8, new ItemStack(Items.COOKED_BEEF, 16));
		beforeDeath.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
		beforeDeath.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
		beforeDeath.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));

		List<ItemEntity> drops = killAndCollectDrops(level, beforeDeath, pos);
		helper.assertTrue(drops.size() == 6, "Expected 6 dropped item stacks, got " + drops.size());

		Player afterRespawn = createTestPlayer(level, playerId, pos);
		// Pick up cobblestone trash first so it occupies hotbar slot 0.
		pickupStack(level, afterRespawn, pos, new ItemStack(Items.COBBLESTONE, 12));
		helper.assertTrue(afterRespawn.getInventory().getItem(0).is(Items.COBBLESTONE), "Trash should occupy slot 0 before loot pickup");

		// Pick up death drops in reversed/scrambled order.
		Collections.reverse(drops);
		for (ItemEntity drop : drops) {
			drop.setNoPickUpDelay();
			drop.playerTouch(afterRespawn);
		}

		Inventory inv = afterRespawn.getInventory();
		helper.assertTrue(inv.getItem(0).is(Items.DIAMOND_SWORD), "Sword must return to slot 0");
		helper.assertTrue(inv.getItem(1).is(Items.DIAMOND_PICKAXE), "Pickaxe must return to slot 1");
		helper.assertTrue(inv.getItem(8).is(Items.COOKED_BEEF) && inv.getItem(8).getCount() == 16, "Food must return to slot 8 with count 16");
		helper.assertTrue(afterRespawn.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.SHIELD), "Shield must return to offhand");
		helper.assertTrue(afterRespawn.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET), "Helmet must auto-equip to head");
		helper.assertTrue(afterRespawn.getItemBySlot(EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE), "Chestplate must auto-equip to chest");
		helper.assertTrue(countItem(inv, Items.COBBLESTONE) == 12, "Displaced cobblestone must not be lost");
		helper.assertTrue(totalItemCount(inv) == 33, "Total item count must match strictly (expected 33, got " + totalItemCount(inv) + ")");
		helper.assertTrue(
				!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerId, level.getServer().overworld().getGameTime()),
				"Snapshot must auto-clear once all remembered slots are restored"
		);
		helper.succeed();
	}

	@GameTest
	public void doesNotReplaceOccupiedArmorSlot(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		UUID playerId = UUID.randomUUID();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));

		Player beforeDeath = createTestPlayer(level, playerId, pos);
		beforeDeath.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));

		List<ItemEntity> drops = killAndCollectDrops(level, beforeDeath, pos);
		helper.assertTrue(drops.size() == 1, "Expected 1 dropped helmet, got " + drops.size());

		Player afterRespawn = createTestPlayer(level, playerId, pos);
		afterRespawn.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));

		for (ItemEntity drop : drops) {
			drop.setNoPickUpDelay();
			drop.playerTouch(afterRespawn);
		}

		Inventory inv = afterRespawn.getInventory();
		helper.assertTrue(afterRespawn.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "Worn iron helmet must remain equipped");
		helper.assertTrue(countInMainInventory(inv, Items.DIAMOND_HELMET) == 1, "Picked up diamond helmet must go into regular inventory");
		helper.assertTrue(totalItemCount(inv) == 2, "Total item count must be 2");
		helper.assertTrue(
				!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerId, level.getServer().overworld().getGameTime()),
				"Occupied equipment slot must be consumed once vanilla pickup succeeds"
		);
		helper.succeed();
	}

	@GameTest
	public void distinguishesEnchantedFromPlainSameItem(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		UUID playerId = UUID.randomUUID();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		Holder<Enchantment> sharpness = level.registryAccess()
				.lookupOrThrow(Registries.ENCHANTMENT)
				.getOrThrow(Enchantments.SHARPNESS);

		ItemStack enchantedSword = new ItemStack(Items.DIAMOND_SWORD);
		enchantedSword.enchant(sharpness, 5);
		ItemStack plainSword = new ItemStack(Items.DIAMOND_SWORD);

		ItemStack diamondBox = new ItemStack(Items.SHULKER_BOX);
		diamondBox.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND))));
		ItemStack emeraldBox = new ItemStack(Items.SHULKER_BOX);
		emeraldBox.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.EMERALD))));

		Player beforeDeath = createTestPlayer(level, playerId, pos);
		beforeDeath.getInventory().setItem(0, enchantedSword.copy());
		beforeDeath.getInventory().setItem(9, plainSword.copy());
		beforeDeath.getInventory().setItem(2, diamondBox.copy());
		beforeDeath.getInventory().setItem(11, emeraldBox.copy());

		List<ItemEntity> drops = killAndCollectDrops(level, beforeDeath, pos);
		helper.assertTrue(drops.size() == 4, "Expected 4 dropped stacks, got " + drops.size());

		// Verify compact hashed NBT (no raw components/container payload) and resilience to removed modded items.
		CompoundTag encoded = encodeData(level);
		CompoundTag playerSnap = findSnapshotTag(encoded, playerId);
		ListTag slotTags = playerSnap.getListOrEmpty("slots");
		Set<String> shulkerHashes = new HashSet<>();
		for (Tag tag : slotTags) {
			CompoundTag entry = (CompoundTag) tag;
			CompoundTag sig = entry.getCompoundOrEmpty("sig");
			helper.assertTrue(!sig.contains("components"), "Encoded signature must not store raw components tag");
			if ("minecraft:shulker_box".equals(sig.getStringOr("item", ""))) {
				String hash = sig.getStringOr("hash", "");
				helper.assertTrue(!hash.isEmpty(), "Shulker box with contents must have a non-empty hash");
				shulkerHashes.add(hash);
			}
		}
		helper.assertTrue(shulkerHashes.size() == 2, "Shulker boxes with different contents must have distinct hashes");
		String encodedNbtText = playerSnap.toString();
		helper.assertTrue(
				!encodedNbtText.contains("minecraft:container") && !encodedNbtText.contains("minecraft:emerald"),
				"Encoded snapshot must not embed container NBT payload"
		);

		CompoundTag ghostSig = new CompoundTag();
		ghostSig.putString("item", "deletedmod:ghost_sword");
		ghostSig.putString("hash", "deadbeef");
		CompoundTag ghostEntry = new CompoundTag();
		ghostEntry.putInt("slot", 20);
		ghostEntry.put("sig", ghostSig);
		slotTags.add(ghostEntry);

		decodeAndInstall(level, encoded);
		level.getServer().getDataStorage().saveAndJoin();

		// Ensure the plain sword is picked up BEFORE the enchanted sword.
		drops.sort((a, b) -> Boolean.compare(a.getItem().isEnchanted(), b.getItem().isEnchanted()));

		Player afterRespawn = createTestPlayer(level, playerId, pos);
		for (ItemEntity drop : drops) {
			drop.setNoPickUpDelay();
			drop.playerTouch(afterRespawn);
		}

		Inventory inv = afterRespawn.getInventory();
		ItemStack slot0 = inv.getItem(0);
		ItemStack slot9 = inv.getItem(9);
		helper.assertTrue(
				slot0.is(Items.DIAMOND_SWORD) && slot0.getEnchantments().getLevel(sharpness) == 5,
				"Enchanted diamond sword must return to slot 0"
		);
		helper.assertTrue(
				slot9.is(Items.DIAMOND_SWORD) && !slot9.isEnchanted(),
				"Plain diamond sword must return to slot 9"
		);
		helper.assertTrue(
				ItemStack.isSameItemSameComponents(inv.getItem(2), diamondBox),
				"Diamond shulker box must return to slot 2"
		);
		helper.assertTrue(
				ItemStack.isSameItemSameComponents(inv.getItem(11), emeraldBox),
				"Emerald shulker box must return to slot 11"
		);
		helper.assertTrue(totalItemCount(inv) == 4, "Total item count must be 4");
		SlotMemoryData.get(level.getServer()).clear(playerId, level.getServer().overworld().getGameTime());
		helper.succeed();
	}

	@GameTest
	public void doesNotCaptureSnapshotWhenKeepInventoryEnabled(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		UUID playerId = UUID.randomUUID();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		boolean previous = level.getGameRules().get(GameRules.KEEP_INVENTORY);

		level.getGameRules().set(GameRules.KEEP_INVENTORY, true, level.getServer());
		try {
			Player player = createTestPlayer(level, playerId, pos);
			player.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
			player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));

			player.die(level.damageSources().genericKill());

			helper.assertTrue(
					!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerId, level.getServer().overworld().getGameTime()),
					"No snapshot may be created when keepInventory is true"
			);
			helper.assertTrue(player.getInventory().getItem(0).is(Items.DIAMOND_SWORD), "Player must keep sword");
		} finally {
			level.getGameRules().set(GameRules.KEEP_INVENTORY, previous, level.getServer());
		}
		helper.succeed();
	}

	@GameTest
	public void plainBackupDoesNotStealEnchantedSlot(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		UUID playerId = UUID.randomUUID();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		Holder<Enchantment> sharpness = level.registryAccess()
				.lookupOrThrow(Registries.ENCHANTMENT)
				.getOrThrow(Enchantments.SHARPNESS);

		ItemStack enchantedSword = new ItemStack(Items.DIAMOND_SWORD);
		enchantedSword.enchant(sharpness, 5);

		Player beforeDeath = createTestPlayer(level, playerId, pos);
		beforeDeath.getInventory().setItem(0, enchantedSword);

		List<ItemEntity> drops = killAndCollectDrops(level, beforeDeath, pos);
		helper.assertTrue(drops.size() == 1, "Expected 1 dropped enchanted sword, got " + drops.size());

		Player afterRespawn = createTestPlayer(level, playerId, pos);
		pickupStack(level, afterRespawn, pos, new ItemStack(Items.DIAMOND_SWORD));
		helper.assertTrue(
				afterRespawn.getInventory().getItem(0).is(Items.DIAMOND_SWORD) && !afterRespawn.getInventory().getItem(0).isEnchanted(),
				"Plain backup sword should land in slot 0 via vanilla pickup"
		);
		helper.assertTrue(
				SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerId, level.getServer().overworld().getGameTime()),
				"Plain backup sword must not consume the enchanted slot from snapshot"
		);

		ItemEntity drop = drops.getFirst();
		drop.setNoPickUpDelay();
		drop.playerTouch(afterRespawn);

		Inventory inv = afterRespawn.getInventory();
		ItemStack slot0 = inv.getItem(0);
		helper.assertTrue(
				slot0.is(Items.DIAMOND_SWORD) && slot0.getEnchantments().getLevel(sharpness) == 5,
				"Enchanted sword must snap to slot 0 and displace plain backup"
		);
		helper.assertTrue(countItem(inv, Items.DIAMOND_SWORD) == 2, "Both diamond swords must be kept");
		helper.assertTrue(totalItemCount(inv) == 2, "Total item count must be 2");
		helper.assertTrue(
				!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerId, level.getServer().overworld().getGameTime()),
				"Snapshot must auto-clear once enchanted sword is restored"
		);
		helper.succeed();
	}

	@GameTest
	public void fullInventoryFallsBackWithoutLossOrDupe(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		UUID playerId = UUID.randomUUID();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));

		Player beforeDeath = createTestPlayer(level, playerId, pos);
		beforeDeath.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));

		List<ItemEntity> drops = killAndCollectDrops(level, beforeDeath, pos);
		helper.assertTrue(drops.size() == 1, "Expected 1 dropped sword, got " + drops.size());
		ItemEntity drop = drops.getFirst();

		Player afterRespawn = createTestPlayer(level, playerId, pos);
		Inventory inv = afterRespawn.getInventory();
		for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
			inv.setItem(i, new ItemStack(Items.COBBLESTONE, 1));
		}

		drop.setNoPickUpDelay();
		drop.playerTouch(afterRespawn);

		long now = level.getServer().overworld().getGameTime();
		helper.assertTrue(inv.getItem(0).is(Items.COBBLESTONE), "Slot 0 must still hold cobblestone");
		helper.assertTrue(
				drop.isAlive() && drop.getItem().is(Items.DIAMOND_SWORD) && drop.getItem().getCount() == 1,
				"Dropped diamond sword must remain intact on the ground with count 1"
		);
		helper.assertTrue(totalItemCount(inv) == 36, "Inventory must still hold exactly 36 items");
		helper.assertTrue(
				SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerId, now),
				"Snapshot must remain active when pickup fails due to full inventory"
		);

		drop.discard();
		SlotMemoryData.get(level.getServer()).clear(playerId, now);
		helper.succeed();
	}

	@GameTest
	public void expiredSnapshotDoesNotRestoreAndClearReportsFalse(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		long now = level.getServer().overworld().getGameTime();

		UUID playerA = UUID.randomUUID();
		Player beforeDeathA = createTestPlayer(level, playerA, pos);
		beforeDeathA.getInventory().setItem(8, new ItemStack(Items.COOKED_BEEF, 4));
		for (ItemEntity drop : killAndCollectDrops(level, beforeDeathA, pos)) {
			drop.discard();
		}

		CompoundTag encodedA = encodeData(level);
		findSnapshotTag(encodedA, playerA).putLong("expires_at", now);
		SlotMemoryData dataA = decodeAndInstall(level, encodedA);
		helper.assertTrue(!dataA.hasActiveSnapshot(playerA, now), "Expired snapshot must not be active");
		helper.assertTrue(!dataA.clear(playerA, now), "Clearing an expired snapshot must report false");

		UUID playerB = UUID.randomUUID();
		Player beforeDeathB = createTestPlayer(level, playerB, pos);
		beforeDeathB.getInventory().setItem(8, new ItemStack(Items.COOKED_BEEF, 4));
		List<ItemEntity> dropsB = killAndCollectDrops(level, beforeDeathB, pos);
		helper.assertTrue(dropsB.size() == 1, "Expected 1 dropped food stack, got " + dropsB.size());

		CompoundTag encodedB = encodeData(level);
		findSnapshotTag(encodedB, playerB).putLong("expires_at", now);
		decodeAndInstall(level, encodedB);

		Player afterRespawnB = createTestPlayer(level, playerB, pos);
		ItemEntity dropB = dropsB.getFirst();
		dropB.setNoPickUpDelay();
		dropB.playerTouch(afterRespawnB);

		Inventory invB = afterRespawnB.getInventory();
		helper.assertTrue(
				invB.getItem(0).is(Items.COOKED_BEEF) && invB.getItem(0).getCount() == 4,
				"Expired snapshot must fall back to vanilla slot 0"
		);
		helper.assertTrue(invB.getItem(8).isEmpty(), "Expired snapshot must not restore to slot 8");
		helper.assertTrue(!SlotMemoryData.hasSnapshot(playerB, level), "Expired snapshot must be auto-cleaned on pickup");
		helper.succeed();
	}

	private static CompoundTag encodeData(ServerLevel level) {
		RegistryOps<Tag> ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
		return (CompoundTag) SlotMemoryData.TYPE.codec()
				.encodeStart(ops, SlotMemoryData.get(level.getServer()))
				.getOrThrow();
	}

	private static SlotMemoryData decodeAndInstall(ServerLevel level, CompoundTag nbt) {
		RegistryOps<Tag> ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
		SlotMemoryData reloaded = SlotMemoryData.TYPE.codec().parse(ops, nbt).getOrThrow();
		level.getServer().getDataStorage().set(SlotMemoryData.TYPE, reloaded);
		return reloaded;
	}

	private static CompoundTag findSnapshotTag(CompoundTag root, UUID playerId) {
		int[] expected = UUIDUtil.uuidToIntArray(playerId);
		for (Tag tag : root.getListOrEmpty("snapshots")) {
			if (tag instanceof CompoundTag snap
					&& Arrays.equals(snap.getIntArray("player").orElse(new int[0]), expected)) {
				return snap;
			}
		}
		throw new AssertionError("Snapshot NBT not found for player " + playerId);
	}

	private static Player createTestPlayer(ServerLevel level, UUID uuid, Vec3 pos) {
		Player player = new Player(level, new GameProfile(uuid, "backinplace-test")) {
			@Override
			public GameType gameMode() {
				return GameType.SURVIVAL;
			}

			@Override
			public boolean isClientAuthoritative() {
				return false;
			}
		};
		player.setPos(pos.x, pos.y, pos.z);
		return player;
	}

	private static List<ItemEntity> killAndCollectDrops(ServerLevel level, Player player, Vec3 pos) {
		AABB box = new AABB(pos, pos).inflate(6.0);
		Set<UUID> beforeIds = new HashSet<>();
		for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class, box)) {
			beforeIds.add(entity.getUUID());
		}

		player.die(level.damageSources().genericKill());

		List<ItemEntity> spawned = new ArrayList<>();
		for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class, box)) {
			if (!beforeIds.contains(entity.getUUID())) {
				spawned.add(entity);
			}
		}
		return spawned;
	}

	private static void pickupStack(ServerLevel level, Player player, Vec3 pos, ItemStack stack) {
		ItemEntity entity = new ItemEntity(level, pos.x, pos.y, pos.z, stack);
		entity.setNoPickUpDelay();
		level.addFreshEntity(entity);
		entity.playerTouch(player);
		if (entity.isAlive()) {
			entity.discard();
		}
	}

	private static int countItem(Inventory inv, net.minecraft.world.item.Item item) {
		int total = 0;
		for (int i = 0; i <= Inventory.SLOT_OFFHAND; i++) {
			ItemStack stack = inv.getItem(i);
			if (stack.is(item)) {
				total += stack.getCount();
			}
		}
		return total;
	}

	private static int countInMainInventory(Inventory inv, net.minecraft.world.item.Item item) {
		int total = 0;
		for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
			ItemStack stack = inv.getItem(i);
			if (stack.is(item)) {
				total += stack.getCount();
			}
		}
		return total;
	}

	private static int totalItemCount(Inventory inv) {
		int total = 0;
		for (int i = 0; i <= Inventory.SLOT_OFFHAND; i++) {
			total += inv.getItem(i).getCount();
		}
		return total;
	}
}
