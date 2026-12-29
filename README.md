# Back in Place

Pick up your death loot and watch every tool, weapon, shield, and armor piece snap right back into its original slot.

**Back in Place** is a lightweight, server-side-friendly Fabric mod for Minecraft **26.4.1** with zero third-party dependencies.

## Features
- Remembers hotbar (`0–8`), main inventory (`9–35`), armor slots, and offhand on death when `keep_inventory` is disabled.
- Restores picked-up items to their exact original slots (matching enchantments, custom names, damage, and component hashes first, then plain item types).
- Safely displaces temporary items to a free slot — never losing or duplicating items.
- Protects strictly better tools, weapons, and armor from being downgraded; auto-upgrades worn armor only when strictly better (respecting Curse of Binding, elytra, enchantments, curses, and free inventory space).
- Stores lightweight item signatures (item ID + SHA-256 hash of non-transient component data) in server `SavedData` with a **10-minute** (12,000 ticks) window across relogs and dimension changes.
- Works on dedicated servers without requiring clients to install the mod.
- Compatible with vanilla drops and grave mods.

## Command
- `/backinplace clear` — clears your active saved death slot layout.

## Requirements
- Minecraft **26.4.1**
- Fabric Loader **0.20.1+**
- Fabric API
- Java **25**

## Building & Testing
```powershell
.\gradlew.bat build runGameTest
```

## License
MIT — see [LICENSE](LICENSE).

## Links (1.0.0)
- Modrinth: https://modrinth.com/mod/back-in-place-fabric (`sScRq0sO`)
- CurseForge: https://www.curseforge.com/minecraft/mc-mods/back-in-place-fabric (`1915860`)
