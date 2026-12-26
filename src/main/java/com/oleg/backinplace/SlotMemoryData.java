package com.oleg.backinplace;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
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

	public static void capture(Player player, ServerLevel level) {
		if (level.getGameRules().get(GameRules.KEEP_INVENTORY)) {
			return;
		}
		MinecraftServer server = level.getServer();
		if (server == null) {
			return;
		}

		Inventory inventory = player.getInventory();
		Map<Integer, ItemSignature> captured = new LinkedHashMap<>();
		for (int slot = 0; slot <= LAST_TRACKED_SLOT; slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (!stack.isEmpty() && !EnchantmentHelper.has(stack, EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP)) {
				captured.put(slot, ItemSignature.from(stack));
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

	public static boolean tryRestore(Inventory inventory, ServerLevel level, ItemStack incoming) {
		MinecraftServer server = level.getServer();
		if (server == null || incoming.isEmpty()) {
			return false;
		}

		SlotMemoryData data = get(server);
		UUID playerId = inventory.player.getUUID();
		PlayerSnapshot snapshot = data.snapshots.get(playerId);
		if (snapshot == null) {
			return false;
		}

		long now = server.overworld().getGameTime();
		if (snapshot.isExpired(now)) {
			data.snapshots.remove(playerId);
			data.setDirty();
			return false;
		}

		boolean placedAny = false;
		while (!incoming.isEmpty()) {
			int targetSlot = findBestSlot(inventory, snapshot, incoming);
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
			data.setDirty();
		}
		return placedAny;
	}

	public boolean clear(UUID playerId) {
		if (this.snapshots.remove(playerId) != null) {
			this.setDirty();
			return true;
		}
		return false;
	}

	public boolean hasActiveSnapshot(UUID playerId, long now) {
		PlayerSnapshot snapshot = this.snapshots.get(playerId);
		return snapshot != null && !snapshot.isExpired(now) && !snapshot.slots.isEmpty();
	}

	private void pruneExpired(long now) {
		this.snapshots.values().removeIf(s -> s.isExpired(now) || s.slots.isEmpty());
	}

	private static int findBestSlot(Inventory inventory, PlayerSnapshot snapshot, ItemStack incoming) {
		int exactSlot = Inventory.NOT_FOUND_INDEX;
		int plainFallback = Inventory.NOT_FOUND_INDEX;
		int anyFallback = Inventory.NOT_FOUND_INDEX;

		for (Map.Entry<Integer, ItemSignature> entry : snapshot.slots.entrySet()) {
			int slot = entry.getKey();
			ItemSignature sig = entry.getValue();
			if (!sig.matchesItem(incoming) || !canPlaceInSlot(inventory, slot, incoming, snapshot)) {
				continue;
			}
			if (sig.matchesExact(incoming)) {
				if (exactSlot == Inventory.NOT_FOUND_INDEX || slotPriority(slot) < slotPriority(exactSlot)) {
					exactSlot = slot;
				}
			} else if (sig.components().isEmpty()) {
				if (plainFallback == Inventory.NOT_FOUND_INDEX || slotPriority(slot) < slotPriority(plainFallback)) {
					plainFallback = slot;
				}
			} else if (anyFallback == Inventory.NOT_FOUND_INDEX || slotPriority(slot) < slotPriority(anyFallback)) {
				anyFallback = slot;
			}
		}

		if (exactSlot != Inventory.NOT_FOUND_INDEX) {
			return exactSlot;
		}
		return plainFallback != Inventory.NOT_FOUND_INDEX ? plainFallback : anyFallback;
	}

	// Prefer equipping armor/offhand first, then hotbar, then main inventory.
	private static int slotPriority(int slot) {
		return slot >= Inventory.INVENTORY_SIZE ? slot - Inventory.INVENTORY_SIZE : slot + 10;
	}

	private static boolean canPlaceInSlot(Inventory inventory, int slot, ItemStack incoming, PlayerSnapshot snapshot) {
		if (slot == Inventory.SLOT_OFFHAND) {
			return inventory.player.getItemBySlot(EquipmentSlot.OFFHAND).isEmpty();
		}
		if (slot >= Inventory.INVENTORY_SIZE) {
			EquipmentSlot eqSlot = Inventory.EQUIPMENT_SLOT_MAPPING.get(slot);
			return eqSlot != null
					&& inventory.player.getItemBySlot(eqSlot).isEmpty()
					&& inventory.player.isEquippableInSlot(incoming, eqSlot);
		}

		ItemStack existing = inventory.getItem(slot);
		if (existing.isEmpty()) {
			return true;
		}
		if (ItemStack.isSameItemSameComponents(existing, incoming)) {
			return existing.isStackable() && existing.getCount() < inventory.getMaxStackSize(existing);
		}
		return findFreeSlotForDisplacement(inventory, slot, snapshot) != Inventory.NOT_FOUND_INDEX;
	}

	private static boolean placeInSlot(Inventory inventory, int slot, ItemStack incoming, PlayerSnapshot snapshot) {
		if (slot == Inventory.SLOT_OFFHAND) {
			if (!inventory.player.getItemBySlot(EquipmentSlot.OFFHAND).isEmpty()) {
				return false;
			}
			ItemStack toPlace = incoming.split(Math.min(incoming.getCount(), inventory.getMaxStackSize(incoming)));
			inventory.player.setItemSlot(EquipmentSlot.OFFHAND, toPlace);
			inventory.setChanged();
			return true;
		}
		if (slot >= Inventory.INVENTORY_SIZE) {
			EquipmentSlot eqSlot = Inventory.EQUIPMENT_SLOT_MAPPING.get(slot);
			if (eqSlot == null
					|| !inventory.player.getItemBySlot(eqSlot).isEmpty()
					|| !inventory.player.isEquippableInSlot(incoming, eqSlot)) {
				return false;
			}
			inventory.player.setItemSlot(eqSlot, incoming.split(1));
			inventory.setChanged();
			return true;
		}

		ItemStack existing = inventory.getItem(slot);
		if (existing.isEmpty()) {
			ItemStack toPlace = incoming.split(Math.min(incoming.getCount(), inventory.getMaxStackSize(incoming)));
			toPlace.setPopTime(Inventory.POP_TIME_DURATION);
			inventory.setItem(slot, toPlace);
			inventory.setChanged();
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

		int freeSlot = findFreeSlotForDisplacement(inventory, slot, snapshot);
		if (freeSlot == Inventory.NOT_FOUND_INDEX) {
			return false;
		}
		inventory.setItem(freeSlot, existing);
		ItemStack toPlace = incoming.split(Math.min(incoming.getCount(), inventory.getMaxStackSize(incoming)));
		toPlace.setPopTime(Inventory.POP_TIME_DURATION);
		inventory.setItem(slot, toPlace);
		inventory.setChanged();
		return true;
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

	private record ItemSignature(Holder<Item> item, DataComponentPatch components) {
		static final Codec<ItemSignature> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Item.CODEC.fieldOf("item").forGetter(ItemSignature::item),
				DataComponentPatch.CODEC.optionalFieldOf("components", DataComponentPatch.EMPTY).forGetter(ItemSignature::components)
		).apply(instance, ItemSignature::new));

		static ItemSignature from(ItemStack stack) {
			return new ItemSignature(
					stack.typeHolder(),
					stack.getComponentsPatch().forget(DataComponentType::isTransient)
			);
		}

		boolean matchesExact(ItemStack stack) {
			return this.item.value() == stack.getItem()
					&& this.components.equals(stack.getComponentsPatch().forget(DataComponentType::isTransient));
		}

		boolean matchesItem(ItemStack stack) {
			return this.item.value() == stack.getItem();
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
