# Back in Place

*Pick up your death loot and watch every tool, weapon, shield, and armor piece snap right back into its original slot.*

Stop spending half a minute manually rearranging your hotbar, shield, and armor after every death. **Back in Place** remembers where every item lived when you died and puts it right back where it belongs as you pick up your items — whether from vanilla drops or a grave mod.

## Features
- **Server-side friendly:** Works in singleplayer and on dedicated Fabric servers without requiring clients to install the mod.
- **Zero extra dependencies:** Requires only Fabric API.
- **Vanilla & grave-mod compatible:** Hooks into player death drops and inventory pickups (`ItemEntity` & `Inventory.add`) without interfering with manual GUI dragging.
- **Smart slot restoration:**
  - Restores hotbar (`0–8`), main inventory (`9–35`), armor slots, and offhand.
  - Matches exact item components first (enchantments, custom names, damage), then falls back to item type (food, torches, blocks).
  - Safely moves temporary items (like picked-up cobblestone) to a free slot when your original slot's item arrives — never losing or duplicating items.
  - Never downgrades strictly better tools or weapons already in your hotbar/inventory.
- **Safe armor & offhand handling:** Auto-equips into empty armor/offhand slots using standard Minecraft `EquipmentSlot` compatibility (supports modded armor and elytra). Upgrades occupied armor slots only when the recovered armor is strictly better (respecting Curse of Binding, elytra/special items, enchantments, and available inventory space).
- **Survives relogs & dimension changes:** Snapshots are stored per-player UUID in world `SavedData` for a 10-minute recovery window and automatically clear once restored or expired.
- **Respects `keepInventory`:** Does nothing when `keep_inventory` is enabled.
- **Anti-dupe by design:** Stores only lightweight item signatures (item ID + SHA-256 hash of non-transient data component patch), never serialized `ItemStack` copies.
- **Optional cleanup command:** Run `/backinplace clear` anytime to discard your active death snapshot.

## Categories
- Utility
- Quality of Life
- Storage / Equipment

## Requirements
- Minecraft **26.4.1**
- Fabric Loader **0.20.1+**
- Fabric API
