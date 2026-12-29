# Back in Place

**Short Summary (for Modrinth / CurseForge, 113 chars):**
> Pick up your death loot and watch every tool, weapon, shield, and armor piece snap right back into its original slot.

Stop spending half a minute manually rearranging your hotbar, shield, and armor after every death. **Back in Place** remembers where every item lived when you died and puts it right back where it belongs as you pick up your items — whether from vanilla drops or a grave mod.

## How It Works
1. **Die (with `keepInventory` off):** The mod records a lightweight signature (item ID + SHA-256 hash of non-transient component data) for every non-empty slot across your hotbar (`0–8`), main inventory (`9–35`), armor slots, and offhand.
2. **Run back to your loot:** Your snapshot stays saved per player UUID in server `SavedData` for **10 minutes** (12,000 ticks), surviving relogs and dimension changes.
3. **Pick up your items:** As items enter your inventory, Back in Place restores them to their original slots — safely moving temporary items aside and never downgrading strictly better gear.

## Features
- **Server-side friendly:** Works in singleplayer and on dedicated Fabric servers without requiring clients to install the mod.
- **Zero extra dependencies:** Requires only Fabric API.
- **Vanilla & grave-mod compatible:** Hooks into player death drops and inventory pickups (`Inventory.add`) without interfering with manual GUI dragging.
- **Smart slot restoration:**
  - Restores hotbar (`0–8`), main inventory (`9–35`), armor slots, and offhand.
  - Matches exact item components first (enchantments, custom names, damage, container contents), then falls back to plain item type (food, torches, blocks).
  - Safely moves temporary items (like picked-up cobblestone) to a free slot when your original slot's item arrives — never losing or duplicating items.
  - Never downgrades strictly better tools or weapons already in your hotbar/inventory.
- **Safe armor & offhand handling:**
  - Auto-equips into empty armor/offhand slots using standard Minecraft `EquipmentSlot` compatibility (supports modded armor and elytra).
  - Upgrades occupied armor slots only when the recovered armor is strictly better — respecting Curse of Binding, elytra, enchantments, curses, and available inventory space.
- **Survives relogs & dimension changes:** Stored in Overworld `SavedData` with a 10-minute expiration window; auto-clears once restored or expired.
- **Respects `keepInventory`:** Does nothing when `keep_inventory` is enabled.
- **Anti-dupe by design:** Stores only item signatures, never serialized `ItemStack` copies.
- **Optional cleanup command:** Run `/backinplace clear` anytime to discard your active death snapshot.

## FAQ
- **Do clients need to install it?** No. It is fully server-side compatible (`environment: "*"`, CurseForge `clientRequired = false`). Installing it on a client also enables it for singleplayer.
- **Can it duplicate or delete items?** No. Only item IDs and component hashes are saved (never item copies). If no safe slot is free for displacement or an armor swap, items stay intact via vanilla behavior.
- **What if I die again while returning to my loot?** The newest death replaces the previous snapshot, preventing stale layouts from interfering.
- **Does it work with graves?** Yes — it captures at the start of `dropEquipment` (before most grave mods intercept drops) and restores on `Inventory.add`.

## Requirements
- Minecraft **26.4.1**
- Fabric Loader **0.20.1+**
- Fabric API
- Java **25**

## Store Metadata (Modrinth / CurseForge)
- **Categories:** Utility, Quality of Life, Storage / Equipment
- **Environment:** Client: Optional · Server: Required
- **Dependencies:** Fabric API (required)
- **License:** MIT
- **Published (1.0.0):**
  - Modrinth: https://modrinth.com/mod/back-in-place-fabric (`sScRq0sO`)
  - CurseForge: https://www.curseforge.com/minecraft/mc-mods/back-in-place-fabric (`1915860`, name: `Back in Place (Fabric)`)
- **Icons:**
  - Web listing upload: `docs/icon-512.png` (512×512)
  - Bundled in JAR: `src/main/resources/assets/backinplace/icon.png` (128×128)
