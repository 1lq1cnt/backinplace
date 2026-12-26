## 1.0.0
- Initial release for Minecraft 26.4.1 (Fabric).
- Remember hotbar, main inventory, armor, and offhand slot signatures on death when `keep_inventory` is disabled.
- Automatically restore picked-up items to their original slots with exact component matching, safe temporary-item displacement, and strictly-better protection for hotbar/inventory tools & weapons.
- Auto-equip into empty armor/offhand slots, and upgrade occupied armor slots only when the recovered armor is strictly better (respecting Curse of Binding, elytra/special items, enchantments, and free inventory space).
- Persist per-player snapshots in server `SavedData` with a 10-minute (12,000 ticks) expiration window across relogs and dimension changes.
- Add `/backinplace clear` command to manually clear an active death snapshot.
