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
import net.minecraft.commands.ParseContext;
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
	public void keepsBetterArmorAndUpgradesWorseArmor(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		long now = level.getServer().overworld().getGameTime();
		Holder<Enchantment> protection = level.registryAccess()
				.lookupOrThrow(Registries.ENCHANTMENT)
				.getOrThrow(Enchantments.PROTECTION);

		// Direction A (no downgrade): wearing Diamond Helmet beats dropped Leather Helmet.
		UUID playerA = UUID.randomUUID();
		Player beforeDeathA = createTestPlayer(level, playerA, pos);
		beforeDeathA.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
		List<ItemEntity> dropsA = killAndCollectDrops(level, beforeDeathA, pos);
		helper.assertTrue(dropsA.size() == 1, "Expected 1 dropped leather helmet, got " + dropsA.size());

		Player afterRespawnA = createTestPlayer(level, playerA, pos);
		afterRespawnA.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
		pickUpDrops(dropsA, afterRespawnA);

		Inventory invA = afterRespawnA.getInventory();
		helper.assertTrue(afterRespawnA.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET), "Worn diamond helmet must remain equipped");
		helper.assertTrue(countInMainInventory(invA, Items.LEATHER_HELMET) == 1, "Leather helmet must go into regular inventory");
		helper.assertTrue(totalItemCount(invA) == 2, "Total item count for direction A must be 2");
		helper.assertTrue(
				!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerA, now),
				"Direction A snapshot must auto-clear"
		);

		// Direction B (auto-upgrade): dropped Diamond Helmet replaces worn Iron Helmet.
		UUID playerB = UUID.randomUUID();
		Player beforeDeathB = createTestPlayer(level, playerB, pos);
		beforeDeathB.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
		List<ItemEntity> dropsB = killAndCollectDrops(level, beforeDeathB, pos);
		helper.assertTrue(dropsB.size() == 1, "Expected 1 dropped diamond helmet, got " + dropsB.size());

		Player afterRespawnB = createTestPlayer(level, playerB, pos);
		afterRespawnB.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
		pickUpDrops(dropsB, afterRespawnB);

		Inventory invB = afterRespawnB.getInventory();
		helper.assertTrue(afterRespawnB.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET), "Dropped diamond helmet must upgrade worn iron helmet");
		helper.assertTrue(countInMainInventory(invB, Items.IRON_HELMET) == 1, "Displaced iron helmet must move into regular inventory");
		helper.assertTrue(totalItemCount(invB) == 2, "Total item count for direction B must be 2");
		helper.assertTrue(
				!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerB, now),
				"Direction B snapshot must auto-clear"
		);

		// Direction C (enchantment upgrade on same armor): Protection IV Diamond Helmet replaces plain Diamond Helmet.
		UUID playerC = UUID.randomUUID();
		ItemStack protDiamondHelmet = new ItemStack(Items.DIAMOND_HELMET);
		protDiamondHelmet.enchant(protection, 4);
		Player beforeDeathC = createTestPlayer(level, playerC, pos);
		beforeDeathC.setItemSlot(EquipmentSlot.HEAD, protDiamondHelmet);
		List<ItemEntity> dropsC = killAndCollectDrops(level, beforeDeathC, pos);
		helper.assertTrue(dropsC.size() == 1, "Expected 1 dropped Protection IV diamond helmet, got " + dropsC.size());

		Player afterRespawnC = createTestPlayer(level, playerC, pos);
		afterRespawnC.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
		pickUpDrops(dropsC, afterRespawnC);

		Inventory invC = afterRespawnC.getInventory();
		ItemStack headC = afterRespawnC.getItemBySlot(EquipmentSlot.HEAD);
		helper.assertTrue(
				headC.is(Items.DIAMOND_HELMET) && headC.getEnchantments().getLevel(protection) == 4,
				"Protection IV diamond helmet must upgrade plain diamond helmet"
		);
		helper.assertTrue(countInMainInventory(invC, Items.DIAMOND_HELMET) == 1, "Displaced plain diamond helmet must move into regular inventory");
		helper.assertTrue(totalItemCount(invC) == 2, "Total item count for direction C must be 2");
		helper.assertTrue(
				!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerC, now),
				"Direction C snapshot must auto-clear"
		);
		helper.succeed();
	}

	@GameTest
	public void armorUpgradeRespectsBindingElytraEnchantmentsAndFullInventory(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		long now = level.getServer().overworld().getGameTime();
		var enchantments = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
		Holder<Enchantment> binding = enchantments.getOrThrow(Enchantments.BINDING_CURSE);
		Holder<Enchantment> protection = enchantments.getOrThrow(Enchantments.PROTECTION);

		// Curse of Binding: must not swap off bound leather helmet.
		UUID playerBinding = UUID.randomUUID();
		Player beforeBinding = createTestPlayer(level, playerBinding, pos);
		beforeBinding.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
		List<ItemEntity> dropsBinding = killAndCollectDrops(level, beforeBinding, pos);
		helper.assertTrue(dropsBinding.size() == 1, "Expected 1 dropped diamond helmet for binding test, got " + dropsBinding.size());

		ItemStack boundLeather = new ItemStack(Items.LEATHER_HELMET);
		boundLeather.enchant(binding, 1);
		Player afterBinding = createTestPlayer(level, playerBinding, pos);
		afterBinding.setItemSlot(EquipmentSlot.HEAD, boundLeather);
		pickUpDrops(dropsBinding, afterBinding);

		Inventory invBinding = afterBinding.getInventory();
		helper.assertTrue(
				afterBinding.getItemBySlot(EquipmentSlot.HEAD).is(Items.LEATHER_HELMET)
						&& afterBinding.getItemBySlot(EquipmentSlot.HEAD).getEnchantments().getLevel(binding) == 1,
				"Curse of Binding leather helmet must remain equipped"
		);
		helper.assertTrue(countInMainInventory(invBinding, Items.DIAMOND_HELMET) == 1, "Diamond helmet must go into regular inventory for binding test");
		helper.assertTrue(totalItemCount(invBinding) == 2, "Total item count for binding test must be 2");
		helper.assertTrue(
				!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerBinding, now),
				"Binding test snapshot must auto-clear"
		);

		// Elytra: must not swap off worn Elytra.
		UUID playerElytra = UUID.randomUUID();
		Player beforeElytra = createTestPlayer(level, playerElytra, pos);
		beforeElytra.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
		List<ItemEntity> dropsElytra = killAndCollectDrops(level, beforeElytra, pos);
		helper.assertTrue(dropsElytra.size() == 1, "Expected 1 dropped diamond chestplate for elytra test, got " + dropsElytra.size());

		Player afterElytra = createTestPlayer(level, playerElytra, pos);
		afterElytra.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
		pickUpDrops(dropsElytra, afterElytra);

		Inventory invElytra = afterElytra.getInventory();
		helper.assertTrue(afterElytra.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA), "Worn elytra must remain equipped");
		helper.assertTrue(countInMainInventory(invElytra, Items.DIAMOND_CHESTPLATE) == 1, "Diamond chestplate must go into regular inventory for elytra test");
		helper.assertTrue(totalItemCount(invElytra) == 2, "Total item count for elytra test must be 2");
		helper.assertTrue(
				!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerElytra, now),
				"Elytra test snapshot must auto-clear"
		);

		// Enchantment protection: plain Diamond Helmet must not replace Protection IV Leather Helmet.
		UUID playerEnch = UUID.randomUUID();
		Player beforeEnch = createTestPlayer(level, playerEnch, pos);
		beforeEnch.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
		List<ItemEntity> dropsEnch = killAndCollectDrops(level, beforeEnch, pos);
		helper.assertTrue(dropsEnch.size() == 1, "Expected 1 dropped plain diamond helmet for enchant test, got " + dropsEnch.size());

		ItemStack protLeather = new ItemStack(Items.LEATHER_HELMET);
		protLeather.enchant(protection, 4);
		Player afterEnch = createTestPlayer(level, playerEnch, pos);
		afterEnch.setItemSlot(EquipmentSlot.HEAD, protLeather);
		pickUpDrops(dropsEnch, afterEnch);

		Inventory invEnch = afterEnch.getInventory();
		helper.assertTrue(
				afterEnch.getItemBySlot(EquipmentSlot.HEAD).is(Items.LEATHER_HELMET)
						&& afterEnch.getItemBySlot(EquipmentSlot.HEAD).getEnchantments().getLevel(protection) == 4,
				"Protection IV leather helmet must remain equipped"
		);
		helper.assertTrue(countInMainInventory(invEnch, Items.DIAMOND_HELMET) == 1, "Plain diamond helmet must go into regular inventory for enchant test");
		helper.assertTrue(totalItemCount(invEnch) == 2, "Total item count for enchant test must be 2");
		helper.assertTrue(
				!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerEnch, now),
				"Enchant test snapshot must auto-clear"
		);

		// Full inventory guard: cannot swap when no slot is free to receive worn helmet.
		UUID playerFull = UUID.randomUUID();
		Player beforeFull = createTestPlayer(level, playerFull, pos);
		beforeFull.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
		List<ItemEntity> dropsFull = killAndCollectDrops(level, beforeFull, pos);
		helper.assertTrue(dropsFull.size() == 1, "Expected 1 dropped diamond helmet for full inventory test, got " + dropsFull.size());
		ItemEntity dropFull = dropsFull.getFirst();

		Player afterFull = createTestPlayer(level, playerFull, pos);
		afterFull.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
		Inventory invFull = afterFull.getInventory();
		for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
			invFull.setItem(i, new ItemStack(Items.COBBLESTONE, 1));
		}

		dropFull.setNoPickUpDelay();
		dropFull.playerTouch(afterFull);

		helper.assertTrue(afterFull.getItemBySlot(EquipmentSlot.HEAD).is(Items.LEATHER_HELMET), "Worn leather helmet must remain equipped when inventory is full");
		helper.assertTrue(
				dropFull.isAlive() && dropFull.getItem().is(Items.DIAMOND_HELMET) && dropFull.getItem().getCount() == 1,
				"Dropped diamond helmet must remain alive on the ground with count 1"
		);
		helper.assertTrue(totalItemCount(invFull) == 37, "Inventory must hold 36 cobble + 1 worn leather helmet (got " + totalItemCount(invFull) + ")");
		helper.assertTrue(
				SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerFull, now),
				"Snapshot must remain active when armor swap fails due to full inventory"
		);
		dropFull.discard();
		SlotMemoryData.get(level.getServer()).clear(playerFull, now);
		helper.succeed();
	}

	@GameTest
	public void doesNotDowngradeBetterToolsAndWeapons(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		long now = level.getServer().overworld().getGameTime();
		var enchantments = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
		Holder<Enchantment> sharpness = enchantments.getOrThrow(Enchantments.SHARPNESS);
		Holder<Enchantment> power = enchantments.getOrThrow(Enchantments.POWER);

		// Upgrade kept (sword + pickaxe).
		UUID playerA = UUID.randomUUID();
		Player beforeA = createTestPlayer(level, playerA, pos);
		beforeA.getInventory().setItem(0, new ItemStack(Items.STONE_SWORD));
		beforeA.getInventory().setItem(1, new ItemStack(Items.STONE_PICKAXE));
		List<ItemEntity> dropsA = killAndCollectDrops(level, beforeA, pos);
		helper.assertTrue(dropsA.size() == 2, "Expected 2 dropped stone tools, got " + dropsA.size());

		Player afterA = createTestPlayer(level, playerA, pos);
		afterA.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
		afterA.getInventory().setItem(1, new ItemStack(Items.IRON_PICKAXE));
		pickUpDrops(dropsA, afterA);

		Inventory invA = afterA.getInventory();
		helper.assertTrue(invA.getItem(0).is(Items.IRON_SWORD), "Iron sword must stay in slot 0");
		helper.assertTrue(invA.getItem(1).is(Items.IRON_PICKAXE), "Iron pickaxe must stay in slot 1");
		helper.assertTrue(countInMainInventory(invA, Items.STONE_SWORD) == 1, "Stone sword must land in regular inventory");
		helper.assertTrue(countInMainInventory(invA, Items.STONE_PICKAXE) == 1, "Stone pickaxe must land in regular inventory");
		helper.assertTrue(totalItemCount(invA) == 4, "Total item count for tool upgrade test must be 4");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerA, now), "Tool upgrade snapshot must auto-clear");

		// Cross-type still restores: Diamond Pickaxe replaces Iron Sword in slot 0.
		UUID playerB = UUID.randomUUID();
		Player beforeB = createTestPlayer(level, playerB, pos);
		beforeB.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
		List<ItemEntity> dropsB = killAndCollectDrops(level, beforeB, pos);
		helper.assertTrue(dropsB.size() == 1, "Expected 1 dropped diamond pickaxe, got " + dropsB.size());

		Player afterB = createTestPlayer(level, playerB, pos);
		afterB.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
		pickUpDrops(dropsB, afterB);

		Inventory invB = afterB.getInventory();
		helper.assertTrue(invB.getItem(0).is(Items.DIAMOND_PICKAXE), "Diamond pickaxe must return to slot 0");
		helper.assertTrue(countInMainInventory(invB, Items.IRON_SWORD) == 1, "Iron sword must be displaced to a free slot");
		helper.assertTrue(totalItemCount(invB) == 2, "Total item count for cross-type test must be 2");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerB, now), "Cross-type snapshot must auto-clear");

		// Enchanted death item still restores over plain higher-tier.
		UUID playerC = UUID.randomUUID();
		ItemStack sharpStoneSword = new ItemStack(Items.STONE_SWORD);
		sharpStoneSword.enchant(sharpness, 2);
		Player beforeC = createTestPlayer(level, playerC, pos);
		beforeC.getInventory().setItem(0, sharpStoneSword);
		List<ItemEntity> dropsC = killAndCollectDrops(level, beforeC, pos);
		helper.assertTrue(dropsC.size() == 1, "Expected 1 dropped Sharpness II stone sword, got " + dropsC.size());

		Player afterC = createTestPlayer(level, playerC, pos);
		afterC.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
		pickUpDrops(dropsC, afterC);

		Inventory invC = afterC.getInventory();
		helper.assertTrue(
				invC.getItem(0).is(Items.STONE_SWORD) && invC.getItem(0).getEnchantments().getLevel(sharpness) == 2,
				"Sharpness II stone sword must return to slot 0"
		);
		helper.assertTrue(countInMainInventory(invC, Items.IRON_SWORD) == 1, "Plain iron sword must be displaced to a free slot");
		helper.assertTrue(totalItemCount(invC) == 2, "Total item count for enchanted death item test must be 2");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerC, now), "Enchanted death item snapshot must auto-clear");

		// Gold pickaxe does NOT block Iron pickaxe.
		UUID playerD = UUID.randomUUID();
		Player beforeD = createTestPlayer(level, playerD, pos);
		beforeD.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
		List<ItemEntity> dropsD = killAndCollectDrops(level, beforeD, pos);
		helper.assertTrue(dropsD.size() == 1, "Expected 1 dropped iron pickaxe, got " + dropsD.size());

		Player afterD = createTestPlayer(level, playerD, pos);
		afterD.getInventory().setItem(0, new ItemStack(Items.GOLDEN_PICKAXE));
		pickUpDrops(dropsD, afterD);

		Inventory invD = afterD.getInventory();
		helper.assertTrue(invD.getItem(0).is(Items.IRON_PICKAXE), "Iron pickaxe must return to slot 0 over golden pickaxe");
		helper.assertTrue(countInMainInventory(invD, Items.GOLDEN_PICKAXE) == 1, "Golden pickaxe must be displaced to a free slot");
		helper.assertTrue(totalItemCount(invD) == 2, "Total item count for gold pickaxe test must be 2");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerD, now), "Gold pickaxe snapshot must auto-clear");

		// Same-item better enchant stays: Power V Bow stays over plain Bow.
		UUID playerE = UUID.randomUUID();
		Player beforeE = createTestPlayer(level, playerE, pos);
		beforeE.getInventory().setItem(2, new ItemStack(Items.BOW));
		List<ItemEntity> dropsE = killAndCollectDrops(level, beforeE, pos);
		helper.assertTrue(dropsE.size() == 1, "Expected 1 dropped plain bow, got " + dropsE.size());

		ItemStack powerBow = new ItemStack(Items.BOW);
		powerBow.enchant(power, 5);
		Player afterE = createTestPlayer(level, playerE, pos);
		afterE.getInventory().setItem(2, powerBow);
		pickUpDrops(dropsE, afterE);

		Inventory invE = afterE.getInventory();
		helper.assertTrue(
				invE.getItem(2).is(Items.BOW) && invE.getItem(2).getEnchantments().getLevel(power) == 5,
				"Power V bow must stay in slot 2"
		);
		helper.assertTrue(countInMainInventory(invE, Items.BOW) == 2, "Plain bow must go into regular inventory alongside Power V bow");
		helper.assertTrue(totalItemCount(invE) == 2, "Total item count for bow test must be 2");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerE, now), "Bow snapshot must auto-clear");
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

	@GameTest
	public void cursedCandidateDoesNotBlockOrUpgrade(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		long now = level.getServer().overworld().getGameTime();
		var enchantments = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
		Holder<Enchantment> vanishing = enchantments.getOrThrow(Enchantments.VANISHING_CURSE);
		Holder<Enchantment> binding = enchantments.getOrThrow(Enchantments.BINDING_CURSE);

		// Cursed iron sword must not block plain stone sword from returning to slot 0.
		UUID playerA = UUID.randomUUID();
		Player beforeA = createTestPlayer(level, playerA, pos);
		beforeA.getInventory().setItem(0, new ItemStack(Items.STONE_SWORD));
		List<ItemEntity> dropsA = killAndCollectDrops(level, beforeA, pos);
		helper.assertTrue(dropsA.size() == 1, "Expected 1 dropped stone sword, got " + dropsA.size());

		ItemStack cursedIronSword = new ItemStack(Items.IRON_SWORD);
		cursedIronSword.enchant(vanishing, 1);
		Player afterA = createTestPlayer(level, playerA, pos);
		afterA.getInventory().setItem(0, cursedIronSword);
		pickUpDrops(dropsA, afterA);

		Inventory invA = afterA.getInventory();
		helper.assertTrue(invA.getItem(0).is(Items.STONE_SWORD), "Stone sword must return to slot 0 over cursed iron sword");
		helper.assertTrue(countInMainInventory(invA, Items.IRON_SWORD) == 1, "Cursed iron sword must be displaced to inventory");
		helper.assertTrue(totalItemCount(invA) == 2, "Total item count for cursed weapon test must be 2");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerA, now), "Cursed weapon snapshot must auto-clear");

		// Cursed diamond helmet must not upgrade worn plain iron helmet.
		UUID playerB = UUID.randomUUID();
		ItemStack cursedDiamondHelmet = new ItemStack(Items.DIAMOND_HELMET);
		cursedDiamondHelmet.enchant(binding, 1);
		Player beforeB = createTestPlayer(level, playerB, pos);
		beforeB.setItemSlot(EquipmentSlot.HEAD, cursedDiamondHelmet);
		List<ItemEntity> dropsB = killAndCollectDrops(level, beforeB, pos);
		helper.assertTrue(dropsB.size() == 1, "Expected 1 dropped cursed diamond helmet, got " + dropsB.size());

		Player afterB = createTestPlayer(level, playerB, pos);
		afterB.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
		pickUpDrops(dropsB, afterB);

		Inventory invB = afterB.getInventory();
		helper.assertTrue(afterB.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "Plain iron helmet must stay equipped over cursed diamond helmet");
		helper.assertTrue(countInMainInventory(invB, Items.DIAMOND_HELMET) == 1, "Cursed diamond helmet must go into regular inventory");
		helper.assertTrue(totalItemCount(invB) == 2, "Total item count for cursed armor test must be 2");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerB, now), "Cursed armor snapshot must auto-clear");
		helper.succeed();
	}

	@GameTest
	public void blockedSlotFallsBackToSecondarySlotAndIdenticalFullSlotConsumes(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		long now = level.getServer().overworld().getGameTime();

		// Slot 0 blocked by iron sword -> stone sword falls back to remembered slot 9.
		UUID playerA = UUID.randomUUID();
		Player beforeA = createTestPlayer(level, playerA, pos);
		beforeA.getInventory().setItem(0, new ItemStack(Items.STONE_SWORD));
		beforeA.getInventory().setItem(9, new ItemStack(Items.STONE_SWORD));
		List<ItemEntity> dropsA = killAndCollectDrops(level, beforeA, pos);
		helper.assertTrue(dropsA.size() == 2, "Expected 2 dropped stone swords, got " + dropsA.size());

		Player afterA = createTestPlayer(level, playerA, pos);
		afterA.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
		pickUpDrops(dropsA, afterA);

		Inventory invA = afterA.getInventory();
		helper.assertTrue(invA.getItem(0).is(Items.IRON_SWORD), "Iron sword must remain in slot 0");
		helper.assertTrue(invA.getItem(9).is(Items.STONE_SWORD), "Stone sword must restore into secondary remembered slot 9");
		helper.assertTrue(countInMainInventory(invA, Items.STONE_SWORD) == 2, "Both stone swords must be present");
		helper.assertTrue(totalItemCount(invA) == 3, "Total item count for fallback test must be 3");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerA, now), "Fallback snapshot must auto-clear");

		// Identical unstackable item already in slot 0 -> consumes snapshot slot on pickup.
		UUID playerB = UUID.randomUUID();
		Player beforeB = createTestPlayer(level, playerB, pos);
		beforeB.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
		List<ItemEntity> dropsB = killAndCollectDrops(level, beforeB, pos);
		helper.assertTrue(dropsB.size() == 1, "Expected 1 dropped diamond sword, got " + dropsB.size());

		Player afterB = createTestPlayer(level, playerB, pos);
		afterB.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
		pickUpDrops(dropsB, afterB);

		Inventory invB = afterB.getInventory();
		helper.assertTrue(countInMainInventory(invB, Items.DIAMOND_SWORD) == 2, "Both identical diamond swords must be kept");
		helper.assertTrue(totalItemCount(invB) == 2, "Total item count for identical slot test must be 2");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerB, now), "Identical unstackable slot must be consumed from snapshot");
		helper.succeed();
	}

	@GameTest
	public void stackedEquippableArmorAndClearCommandWorkCleanly(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		Vec3 pos = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
		long now = level.getServer().overworld().getGameTime();

		UUID playerId = UUID.randomUUID();
		Player beforeDeath = createTestPlayer(level, playerId, pos);
		beforeDeath.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
		List<ItemEntity> drops = killAndCollectDrops(level, beforeDeath, pos);
		helper.assertTrue(drops.size() == 1, "Expected 1 dropped carved pumpkin, got " + drops.size());
		for (ItemEntity drop : drops) {
			drop.discard();
		}

		Player afterRespawn = createTestPlayer(level, playerId, pos);
		pickupStack(level, afterRespawn, pos, new ItemStack(Items.CARVED_PUMPKIN, 3));

		Inventory inv = afterRespawn.getInventory();
		helper.assertTrue(afterRespawn.getItemBySlot(EquipmentSlot.HEAD).is(Items.CARVED_PUMPKIN), "One carved pumpkin must equip to head");
		helper.assertTrue(afterRespawn.getItemBySlot(EquipmentSlot.HEAD).getCount() == 1, "Head slot must hold exactly 1 carved pumpkin");
		helper.assertTrue(countInMainInventory(inv, Items.CARVED_PUMPKIN) == 2, "Remaining 2 carved pumpkins must land in regular inventory");
		helper.assertTrue(totalItemCount(inv) == 3, "Total item count must be 3");
		helper.assertTrue(!SlotMemoryData.get(level.getServer()).hasActiveSnapshot(playerId, now), "Pumpkin snapshot must auto-clear");

		try {
			var parsed = level.getServer().getCommands().parseBox().parse(
					"backinplace clear",
					ParseContext.of(level.getServer().createCommandSourceStack())
			);
			helper.assertTrue(!parsed.isEmpty(), "/backinplace clear command must be registered on server");
			parsed.unpack();
		} catch (Exception e) {
			throw new AssertionError("/backinplace clear command failed to parse", e);
		}
		helper.succeed();
	}

	private static void pickUpDrops(List<ItemEntity> drops, Player player) {
		for (ItemEntity drop : drops) {
			drop.setNoPickUpDelay();
			drop.playerTouch(player);
		}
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
