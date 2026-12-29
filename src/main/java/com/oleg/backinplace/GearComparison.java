package com.oleg.backinplace;

import com.mojang.datafixers.util.Either;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Block;

final class GearComparison {
	private static final double BASE_ATTACK_DAMAGE = 1.0;

	private GearComparison() {
	}

	// shortcut: situational perks (gold piglin safety, turtle shell water breathing) cannot be inferred from attribute components.
	static boolean isStrictlyBetterArmor(ItemStack candidate, ItemStack baseline, EquipmentSlot slot) {
		if (!slot.isArmor() || candidate.isEmpty() || baseline.isEmpty()) {
			return false;
		}
		if (candidate.has(DataComponents.GLIDER) || baseline.has(DataComponents.GLIDER)) {
			return false;
		}

		double candArmor = attr(candidate, Attributes.ARMOR, slot, 0.0);
		double baseArmor = attr(baseline, Attributes.ARMOR, slot, 0.0);
		if (candArmor <= 0.0 || baseArmor <= 0.0) {
			return false;
		}
		double candTough = attr(candidate, Attributes.ARMOR_TOUGHNESS, slot, 0.0);
		double baseTough = attr(baseline, Attributes.ARMOR_TOUGHNESS, slot, 0.0);
		double candKb = attr(candidate, Attributes.KNOCKBACK_RESISTANCE, slot, 0.0);
		double baseKb = attr(baseline, Attributes.KNOCKBACK_RESISTANCE, slot, 0.0);

		int enchCmp = compareEnchantments(candidate, baseline);
		if (enchCmp < 0) {
			return false;
		}
		int candDur = candidate.getMaxDamage();
		int baseDur = baseline.getMaxDamage();
		if (candDur > 0 && baseDur > 0 && candDur < baseDur) {
			return false;
		}
		if (candArmor < baseArmor || candTough < baseTough || candKb < baseKb) {
			return false;
		}
		return candArmor > baseArmor
				|| candTough > baseTough
				|| candKb > baseKb
				|| enchCmp > 0
				|| (candDur > 0 && baseDur > 0 && candDur > baseDur);
	}

	static boolean isStrictlyBetterSlotItem(ItemStack candidate, ItemStack baseline) {
		if (candidate.isEmpty() || baseline.isEmpty() || candidate.isStackable() || baseline.isStackable()) {
			return false;
		}
		int enchCmp = compareEnchantments(candidate, baseline);
		if (enchCmp < 0) {
			return false;
		}
		int candDur = candidate.getMaxDamage();
		int baseDur = baseline.getMaxDamage();
		if (candDur > 0 && baseDur > 0 && candDur < baseDur) {
			return false;
		}

		Tool candTool = candidate.get(DataComponents.TOOL);
		Tool baseTool = baseline.get(DataComponents.TOOL);
		if (candTool != null && baseTool != null) {
			Map<Either<TagKey<Block>, List<Holder<Block>>>, Float> candMines = speedMap(candTool, true);
			Map<Either<TagKey<Block>, List<Holder<Block>>>, Float> baseMines = speedMap(baseTool, true);
			if (!candMines.isEmpty() && !baseMines.isEmpty()) {
				Map<Either<TagKey<Block>, List<Holder<Block>>>, Float> candOverrides = speedMap(candTool, false);
				Map<Either<TagKey<Block>, List<Holder<Block>>>, Float> baseOverrides = speedMap(baseTool, false);
				if (candidate.has(DataComponents.WEAPON) != baseline.has(DataComponents.WEAPON)
						|| candTool.defaultMiningSpeed() < baseTool.defaultMiningSpeed()
						|| isStricterDeny(candTool, baseTool)) {
					return false;
				}
				int mineCmp = compareSpeedMaps(candMines, baseMines);
				int overrideCmp = compareSpeedMaps(candOverrides, baseOverrides);
				if (mineCmp < 0 || overrideCmp < 0) {
					return false;
				}
				double candDmg = attr(candidate, Attributes.ATTACK_DAMAGE, EquipmentSlot.MAINHAND, BASE_ATTACK_DAMAGE);
				double baseDmg = attr(baseline, Attributes.ATTACK_DAMAGE, EquipmentSlot.MAINHAND, BASE_ATTACK_DAMAGE);
				double candAtkSpd = attr(candidate, Attributes.ATTACK_SPEED, EquipmentSlot.MAINHAND, Attributes.DEFAULT_ATTACK_SPEED);
				double baseAtkSpd = attr(baseline, Attributes.ATTACK_SPEED, EquipmentSlot.MAINHAND, Attributes.DEFAULT_ATTACK_SPEED);
				if (candDmg < baseDmg || candAtkSpd < baseAtkSpd) {
					return false;
				}
				return mineCmp > 0
						|| overrideCmp > 0
						|| candTool.defaultMiningSpeed() > baseTool.defaultMiningSpeed()
						|| candDmg > baseDmg
						|| candAtkSpd > baseAtkSpd
						|| enchCmp > 0
						|| (candDur > 0 && baseDur > 0 && candDur > baseDur);
			}
			if (!candidate.is(baseline.getItem())) {
				return false;
			}
		} else if (candTool != null || baseTool != null) {
			return false;
		} else if (candidate.has(DataComponents.WEAPON) && baseline.has(DataComponents.WEAPON)) {
			double candDmg = attr(candidate, Attributes.ATTACK_DAMAGE, EquipmentSlot.MAINHAND, BASE_ATTACK_DAMAGE);
			double baseDmg = attr(baseline, Attributes.ATTACK_DAMAGE, EquipmentSlot.MAINHAND, BASE_ATTACK_DAMAGE);
			if (candDmg > BASE_ATTACK_DAMAGE && baseDmg > BASE_ATTACK_DAMAGE) {
				double candAtkSpd = attr(candidate, Attributes.ATTACK_SPEED, EquipmentSlot.MAINHAND, Attributes.DEFAULT_ATTACK_SPEED);
				double baseAtkSpd = attr(baseline, Attributes.ATTACK_SPEED, EquipmentSlot.MAINHAND, Attributes.DEFAULT_ATTACK_SPEED);
				if (candDmg < baseDmg || candAtkSpd < baseAtkSpd) {
					return false;
				}
				return candDmg > baseDmg
						|| candAtkSpd > baseAtkSpd
						|| enchCmp > 0
						|| (candDur > 0 && baseDur > 0 && candDur > baseDur);
			}
		}

		if (candidate.is(baseline.getItem()) && candDur > 0 && baseDur > 0) {
			double candDmg = attr(candidate, Attributes.ATTACK_DAMAGE, EquipmentSlot.MAINHAND, BASE_ATTACK_DAMAGE);
			double baseDmg = attr(baseline, Attributes.ATTACK_DAMAGE, EquipmentSlot.MAINHAND, BASE_ATTACK_DAMAGE);
			double candAtkSpd = attr(candidate, Attributes.ATTACK_SPEED, EquipmentSlot.MAINHAND, Attributes.DEFAULT_ATTACK_SPEED);
			double baseAtkSpd = attr(baseline, Attributes.ATTACK_SPEED, EquipmentSlot.MAINHAND, Attributes.DEFAULT_ATTACK_SPEED);
			return candDmg >= baseDmg && candAtkSpd >= baseAtkSpd && enchCmp > 0;
		}
		return false;
	}

	private static Map<Either<TagKey<Block>, List<Holder<Block>>>, Float> speedMap(Tool tool, boolean drops) {
		Map<Either<TagKey<Block>, List<Holder<Block>>>, Float> map = new HashMap<>();
		for (Tool.Rule rule : tool.rules()) {
			if (rule.correctForDrops().orElse(false) == drops && rule.speed().isPresent()) {
				map.merge(rule.blocks().unwrap(), rule.speed().get(), Math::max);
			}
		}
		return map;
	}

	private static int compareSpeedMaps(
			Map<Either<TagKey<Block>, List<Holder<Block>>>, Float> cand,
			Map<Either<TagKey<Block>, List<Holder<Block>>>, Float> base) {
		if (!cand.keySet().equals(base.keySet())) {
			return -1;
		}
		boolean better = false;
		for (Map.Entry<Either<TagKey<Block>, List<Holder<Block>>>, Float> entry : cand.entrySet()) {
			float c = entry.getValue();
			float b = base.get(entry.getKey());
			if (c < b) {
				return -1;
			}
			if (c > b) {
				better = true;
			}
		}
		return better ? 1 : 0;
	}

	private static boolean isStricterDeny(Tool candTool, Tool baseTool) {
		for (Tool.Rule cr : candTool.rules()) {
			if (!Optional.of(false).equals(cr.correctForDrops())) {
				continue;
			}
			if (hasMatchingDeny(baseTool, cr.blocks())) {
				continue;
			}
			if (!cr.blocks().isBound()) {
				return true;
			}
			for (Holder<Block> block : cr.blocks()) {
				if (!isDeniedBy(baseTool, block)) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean hasMatchingDeny(Tool tool, HolderSet<Block> blocks) {
		Either<TagKey<Block>, List<Holder<Block>>> target = blocks.unwrap();
		for (Tool.Rule rule : tool.rules()) {
			if (Optional.of(false).equals(rule.correctForDrops()) && rule.blocks().unwrap().equals(target)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isDeniedBy(Tool tool, Holder<Block> block) {
		for (Tool.Rule rule : tool.rules()) {
			if (Optional.of(false).equals(rule.correctForDrops()) && rule.blocks().contains(block)) {
				return true;
			}
		}
		return false;
	}

	private static int compareEnchantments(ItemStack better, ItemStack worse) {
		ItemEnchantments bEnch = better.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
		ItemEnchantments wEnch = worse.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
		boolean strictlyBetter = false;

		for (Object2IntMap.Entry<Holder<Enchantment>> e : wEnch.entrySet()) {
			Holder<Enchantment> ench = e.getKey();
			int wLevel = e.getIntValue();
			int bLevel = bEnch.getLevel(ench);
			if (ench.is(EnchantmentTags.CURSE)) {
				if (bLevel < wLevel) {
					strictlyBetter = true;
				}
			} else {
				if (bLevel < wLevel) {
					return -1;
				}
				if (bLevel > wLevel) {
					strictlyBetter = true;
				}
			}
		}

		for (Object2IntMap.Entry<Holder<Enchantment>> e : bEnch.entrySet()) {
			Holder<Enchantment> ench = e.getKey();
			int bLevel = e.getIntValue();
			int wLevel = wEnch.getLevel(ench);
			if (ench.is(EnchantmentTags.CURSE)) {
				if (bLevel > wLevel) {
					return -1;
				}
			} else if (bLevel > wLevel) {
				strictlyBetter = true;
			}
		}

		return strictlyBetter ? 1 : 0;
	}

	private static double attr(ItemStack stack, Holder<Attribute> attribute, EquipmentSlot slot, double base) {
		return stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY)
				.compute(attribute, base, slot);
	}
}
