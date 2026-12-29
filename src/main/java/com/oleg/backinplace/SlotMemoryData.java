package com.oleg.backinplace;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CollectionTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class SlotMemoryData extends SavedData {
	public static final long WINDOW_TICKS = 12_000L; // 10 minutes at 20 TPS
	private static final int LAST_TRACKED_SLOT = Inventory.SLOT_OFFHAND;

	private static final Codec<SlotMemoryData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			PlayerSnapshot.CODEC.listOf()
					.optionalFieldOf("snapshots", List.of())
					.forGetter(data -> data.snapshots.entrySet().stream()
							.map(e -> PlayerSnapshot.toRecord(e.getKey(), e.getValue()))
							.toList())
	).apply(instance, SlotMemoryData::new));

	public static final SavedDataType<SlotMemoryData> TYPE = new SavedDataType<>(
			Backinplace.id("slot_memory"),
			SlotMemoryData::new,
			CODEC,
			null
	);

	private final Map<UUID, PlayerSnapshot> snapshots = new HashMap<>();

	public SlotMemoryData() {
	}

	private SlotMemoryData(List<PlayerSnapshot.Saved> loaded) {
		for (PlayerSnapshot.Saved saved : loaded) {
			if (!saved.entries().isEmpty()) {
				Map<Integer, ItemSignature> slotMap = new LinkedHashMap<>();
				for (SlotEntry entry : saved.entries()) {
					slotMap.put(entry.slot(), entry.signature());
				}
				this.snapshots.put(saved.playerId(), new PlayerSnapshot(saved.expiresAt(), slotMap));
			}
		}
	}

	public static SlotMemoryData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public static boolean hasSnapshot(UUID playerId, ServerLevel level) {
		MinecraftServer server = level.getServer();
		return server != null && get(server).snapshots.containsKey(playerId);
	}

	public static void capture(Player player, ServerLevel level) {
		if (level.getGameRules().get(GameRules.KEEP_INVENTORY)) {
			return;
		}
		MinecraftServer server = level.getServer();
		if (server == null) {
			return;
		}

		Inventory inventory = player.getInventory();
		HolderLookup.Provider registries = server.registryAccess();
		Map<Integer, ItemSignature> captured = new LinkedHashMap<>();
		for (int slot = 0; slot <= LAST_TRACKED_SLOT; slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (!stack.isEmpty() && !EnchantmentHelper.has(stack, EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP)) {
				captured.put(slot, ItemSignature.from(stack, registries));
			}
		}
		if (captured.isEmpty()) {
			return;
		}

		long now = server.overworld().getGameTime();
		SlotMemoryData data = get(server);
		data.pruneExpired(now);
		data.snapshots.put(player.getUUID(), new PlayerSnapshot(now + WINDOW_TICKS, captured));
		data.setDirty();
	}

	public static boolean restoreOrFallback(Inventory inventory, ServerLevel level, ItemStack incoming, BooleanSupplier vanillaAdd) {
		MinecraftServer server = level.getServer();
		if (server == null || incoming.isEmpty()) {
			return vanillaAdd.getAsBoolean();
		}

		SlotMemoryData data = get(server);
		UUID playerId = inventory.player.getUUID();
		PlayerSnapshot snapshot = data.snapshots.get(playerId);
		if (snapshot == null) {
			return vanillaAdd.getAsBoolean();
		}

		long now = server.overworld().getGameTime();
		if (snapshot.isExpired(now)) {
			data.snapshots.remove(playerId);
			data.setDirty();
			return vanillaAdd.getAsBoolean();
		}

		ItemSignature incomingSig = ItemSignature.from(incoming, server.registryAccess());
		boolean placedAny = false;
		while (!incoming.isEmpty()) {
			int targetSlot = findBestSlot(inventory, snapshot, incoming, incomingSig);
			if (targetSlot == Inventory.NOT_FOUND_INDEX) {
				break;
			}
			if (!placeInSlot(inventory, targetSlot, incoming, snapshot)) {
				break;
			}
			snapshot.slots.remove(targetSlot);
			placedAny = true;
			if (snapshot.slots.isEmpty()) {
				data.snapshots.remove(playerId);
				break;
			}
		}

		if (placedAny) {
			if (!incoming.isEmpty()) {
				vanillaAdd.getAsBoolean();
			}
			data.setDirty();
			return true;
		}

		int blockedSlot = findBlockedSlot(inventory, snapshot, incoming, incomingSig);
		boolean vanillaAdded = vanillaAdd.getAsBoolean();
		if (vanillaAdded && blockedSlot != Inventory.NOT_FOUND_INDEX) {
			snapshot.slots.remove(blockedSlot);
			if (snapshot.slots.isEmpty()) {
				data.snapshots.remove(playerId);
			}
			data.setDirty();
		}
		return vanillaAdded;
	}

	public boolean clear(UUID playerId, long now) {
		PlayerSnapshot removed = this.snapshots.remove(playerId);
		if (removed == null) {
			return false;
		}
		this.setDirty();
		return !removed.isExpired(now) && !removed.slots.isEmpty();
	}

	public boolean hasActiveSnapshot(UUID playerId, long now) {
		PlayerSnapshot snapshot = this.snapshots.get(playerId);
		return snapshot != null && !snapshot.isExpired(now) && !snapshot.slots.isEmpty();
	}

	private void pruneExpired(long now) {
		this.snapshots.values().removeIf(s -> s.isExpired(now) || s.slots.isEmpty());
	}

	private static int findBestSlot(Inventory inventory, PlayerSnapshot snapshot, ItemStack incoming, ItemSignature incomingSig) {
		return findMatchingSlot(snapshot, incomingSig, slot -> canPlaceInSlot(inventory, slot, incoming, snapshot));
	}

	private static int findBlockedSlot(Inventory inventory, PlayerSnapshot snapshot, ItemStack incoming, ItemSignature incomingSig) {
		return findMatchingSlot(snapshot, incomingSig, slot -> isBlockedSlot(inventory, slot, incoming));
	}

	private static int findMatchingSlot(PlayerSnapshot snapshot, ItemSignature incomingSig, IntPredicate eligible) {
		int exactSlot = Inventory.NOT_FOUND_INDEX;
		int plainFallback = Inventory.NOT_FOUND_INDEX;

		for (Map.Entry<Integer, ItemSignature> entry : snapshot.slots.entrySet()) {
			int slot = entry.getKey();
			ItemSignature sig = entry.getValue();
			if (!sig.matchesItem(incomingSig) || !eligible.test(slot)) {
				continue;
			}
			if (sig.matchesExact(incomingSig)) {
				if (exactSlot == Inventory.NOT_FOUND_INDEX || slotPriority(slot) < slotPriority(exactSlot)) {
					exactSlot = slot;
				}
			} else if (sig.isPlain()) {
				if (plainFallback == Inventory.NOT_FOUND_INDEX || slotPriority(slot) < slotPriority(plainFallback)) {
					plainFallback = slot;
				}
			}
		}

		return exactSlot != Inventory.NOT_FOUND_INDEX ? exactSlot : plainFallback;
	}

	// Prefer equipping armor/offhand first, then hotbar, then main inventory.
	private static int slotPriority(int slot) {
		return slot >= Inventory.INVENTORY_SIZE ? slot - Inventory.INVENTORY_SIZE : slot + 10;
	}

	private static boolean isArmorUpgradeEligible(Inventory inventory, EquipmentSlot eqSlot, ItemStack incoming, ItemStack worn) {
		return eqSlot.isArmor()
				&& inventory.player.isEquippableInSlot(incoming, eqSlot)
				&& (inventory.player.isCreative() || !EnchantmentHelper.has(worn, EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE))
				&& GearComparison.isStrictlyBetterArmor(incoming, worn, eqSlot);
	}

	private static boolean isBlockedSlot(Inventory inventory, int slot, ItemStack incoming) {
		if (slot >= Inventory.INVENTORY_SIZE) {
			EquipmentSlot eqSlot = Inventory.EQUIPMENT_SLOT_MAPPING.get(slot);
			return eqSlot != null
					&& !inventory.player.getItemBySlot(eqSlot).isEmpty()
					&& (eqSlot == EquipmentSlot.OFFHAND || inventory.player.isEquippableInSlot(incoming, eqSlot));
		}
		ItemStack existing = inventory.getItem(slot);
		if (existing.isEmpty()) {
			return false;
		}
		if (ItemStack.isSameItemSameComponents(existing, incoming)) {
			return !existing.isStackable() || existing.getCount() >= inventory.getMaxStackSize(existing);
		}
		return GearComparison.isStrictlyBetterSlotItem(existing, incoming);
	}

	private static boolean canPlaceInSlot(Inventory inventory, int slot, ItemStack incoming, PlayerSnapshot snapshot) {
		if (slot >= Inventory.INVENTORY_SIZE) {
			EquipmentSlot eqSlot = Inventory.EQUIPMENT_SLOT_MAPPING.get(slot);
			if (eqSlot == null) {
				return false;
			}
			ItemStack worn = inventory.player.getItemBySlot(eqSlot);
			if (worn.isEmpty()) {
				return eqSlot == EquipmentSlot.OFFHAND || inventory.player.isEquippableInSlot(incoming, eqSlot);
			}
			return isArmorUpgradeEligible(inventory, eqSlot, incoming, worn)
					&& findFreeSlotForDisplacement(inventory, Inventory.NOT_FOUND_INDEX, snapshot) != Inventory.NOT_FOUND_INDEX;
		}

		ItemStack existing = inventory.getItem(slot);
		if (existing.isEmpty()) {
			return true;
		}
		if (ItemStack.isSameItemSameComponents(existing, incoming)) {
			return existing.isStackable() && existing.getCount() < inventory.getMaxStackSize(existing);
		}
		if (GearComparison.isStrictlyBetterSlotItem(existing, incoming)) {
			return false;
		}
		return findFreeSlotForDisplacement(inventory, slot, snapshot) != Inventory.NOT_FOUND_INDEX;
	}

	private static boolean placeInSlot(Inventory inventory, int slot, ItemStack incoming, PlayerSnapshot snapshot) {
		if (slot >= Inventory.INVENTORY_SIZE) {
			EquipmentSlot eqSlot = Inventory.EQUIPMENT_SLOT_MAPPING.get(slot);
			if (eqSlot == null) {
				return false;
			}
			ItemStack worn = inventory.player.getItemBySlot(eqSlot);
			if (worn.isEmpty()) {
				int take = eqSlot == EquipmentSlot.OFFHAND
						? Math.min(incoming.getCount(), inventory.getMaxStackSize(incoming))
						: 1;
				inventory.player.setItemSlot(eqSlot, incoming.split(take));
				inventory.setChanged();
				return true;
			}
			if (!isArmorUpgradeEligible(inventory, eqSlot, incoming, worn)) {
				return false;
			}
			int freeSlot = findFreeSlotForDisplacement(inventory, Inventory.NOT_FOUND_INDEX, snapshot);
			if (freeSlot == Inventory.NOT_FOUND_INDEX) {
				return false;
			}
			ItemStack oldWorn = worn.copy();
			inventory.player.setItemSlot(eqSlot, incoming.split(1));
			inventory.setItem(freeSlot, oldWorn);
			inventory.setChanged();
			return true;
		}

		ItemStack existing = inventory.getItem(slot);
		if (existing.isEmpty()) {
			putSplit(inventory, slot, incoming);
			return true;
		}
		if (ItemStack.isSameItemSameComponents(existing, incoming)) {
			int space = existing.isStackable() ? inventory.getMaxStackSize(existing) - existing.getCount() : 0;
			if (space <= 0) {
				return false;
			}
			int toAdd = Math.min(incoming.getCount(), space);
			existing.grow(toAdd);
			existing.setPopTime(Inventory.POP_TIME_DURATION);
			incoming.shrink(toAdd);
			inventory.setChanged();
			return true;
		}
		if (GearComparison.isStrictlyBetterSlotItem(existing, incoming)) {
			return false;
		}

		int freeSlot = findFreeSlotForDisplacement(inventory, slot, snapshot);
		if (freeSlot == Inventory.NOT_FOUND_INDEX) {
			return false;
		}
		inventory.setItem(freeSlot, existing);
		putSplit(inventory, slot, incoming);
		return true;
	}

	private static void putSplit(Inventory inventory, int slot, ItemStack incoming) {
		ItemStack toPlace = incoming.split(Math.min(incoming.getCount(), inventory.getMaxStackSize(incoming)));
		toPlace.setPopTime(Inventory.POP_TIME_DURATION);
		inventory.setItem(slot, toPlace);
		inventory.setChanged();
	}

	private static int findFreeSlotForDisplacement(Inventory inventory, int excludeSlot, PlayerSnapshot snapshot) {
		for (int i = Inventory.SELECTION_SIZE; i < Inventory.INVENTORY_SIZE; i++) {
			if (i != excludeSlot && inventory.getItem(i).isEmpty() && !snapshot.slots.containsKey(i)) {
				return i;
			}
		}
		for (int i = 0; i < Inventory.SELECTION_SIZE; i++) {
			if (i != excludeSlot && inventory.getItem(i).isEmpty() && !snapshot.slots.containsKey(i)) {
				return i;
			}
		}
		for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
			if (i != excludeSlot && inventory.getItem(i).isEmpty()) {
				return i;
			}
		}
		return Inventory.NOT_FOUND_INDEX;
	}

	private record ItemSignature(Identifier itemId, String componentHash) {
		private static final String UNHASHABLE = "?";

		static final Codec<ItemSignature> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Identifier.CODEC.fieldOf("item").forGetter(ItemSignature::itemId),
				Codec.STRING.optionalFieldOf("hash", "").forGetter(ItemSignature::componentHash)
		).apply(instance, ItemSignature::new));

		static ItemSignature from(ItemStack stack, HolderLookup.Provider registries) {
			Identifier itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
			DataComponentPatch cleaned = stack.getComponentsPatch().forget(DataComponentType::isTransient);
			String hash = cleaned.isEmpty() ? "" : hashPatch(cleaned, registries);
			return new ItemSignature(itemId, hash);
		}

		boolean matchesExact(ItemSignature other) {
			return this.itemId.equals(other.itemId) && this.componentHash.equals(other.componentHash);
		}

		boolean matchesItem(ItemSignature other) {
			return this.itemId.equals(other.itemId);
		}

		boolean isPlain() {
			return this.componentHash.isEmpty();
		}

		private static String hashPatch(DataComponentPatch patch, HolderLookup.Provider registries) {
			try {
				Optional<Tag> encoded = DataComponentPatch.CODEC
						.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), patch)
						.result();
				if (encoded.isEmpty()) {
					return UNHASHABLE;
				}
				MessageDigest digest = MessageDigest.getInstance("SHA-256");
				hashTag(encoded.get(), digest);
				return HexFormat.of().formatHex(digest.digest());
			} catch (Exception ignored) {
				return UNHASHABLE;
			}
		}

		private static void hashTag(Tag tag, MessageDigest digest) {
			digest.update(tag.getId());
			if (tag instanceof CompoundTag compound) {
				List<Map.Entry<String, Tag>> entries = new ArrayList<>(compound.entrySet());
				entries.sort(Map.Entry.comparingByKey());
				updateInt(digest, entries.size());
				for (Map.Entry<String, Tag> entry : entries) {
					updateString(digest, entry.getKey());
					hashTag(entry.getValue(), digest);
				}
			} else if (tag instanceof CollectionTag collection) {
				updateInt(digest, collection.size());
				for (Tag element : collection) {
					hashTag(element, digest);
				}
			} else {
				updateString(digest, tag.toString());
			}
		}

		private static void updateInt(MessageDigest digest, int value) {
			digest.update((byte) (value >>> 24));
			digest.update((byte) (value >>> 16));
			digest.update((byte) (value >>> 8));
			digest.update((byte) value);
		}

		private static void updateString(MessageDigest digest, String value) {
			byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
			updateInt(digest, bytes.length);
			digest.update(bytes);
		}
	}

	private record SlotEntry(int slot, ItemSignature signature) {
		static final Codec<SlotEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.intRange(0, LAST_TRACKED_SLOT).fieldOf("slot").forGetter(SlotEntry::slot),
				ItemSignature.CODEC.fieldOf("sig").forGetter(SlotEntry::signature)
		).apply(instance, SlotEntry::new));
	}

	private static final class PlayerSnapshot {
		static final Codec<Saved> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				UUIDUtil.CODEC.fieldOf("player").forGetter(Saved::playerId),
				Codec.LONG.fieldOf("expires_at").forGetter(Saved::expiresAt),
				SlotEntry.CODEC.listOf().fieldOf("slots").forGetter(Saved::entries)
		).apply(instance, Saved::new));

		final long expiresAt;
		final Map<Integer, ItemSignature> slots;

		PlayerSnapshot(long expiresAt, Map<Integer, ItemSignature> slots) {
			this.expiresAt = expiresAt;
			this.slots = slots;
		}

		boolean isExpired(long now) {
			return now >= this.expiresAt;
		}

		static Saved toRecord(UUID playerId, PlayerSnapshot snapshot) {
			List<SlotEntry> entries = snapshot.slots.entrySet().stream()
					.map(e -> new SlotEntry(e.getKey(), e.getValue()))
					.toList();
			return new Saved(playerId, snapshot.expiresAt, entries);
		}

		record Saved(UUID playerId, long expiresAt, List<SlotEntry> entries) {
		}
	}
}
