package com.oleg.backinplace.gametest;

import com.oleg.backinplace.Backinplace;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;

public class BackinplaceGameTest {
	@GameTest
	public void exampleItemAndRecipeRegistered(GameTestHelper helper) {
		helper.assertTrue(
				BuiltInRegistries.ITEM.containsKey(Backinplace.id("example_item")),
				"example_item must be registered"
		);
		boolean hasRecipe = helper.getLevel().recipeAccess()
				.byKey(ResourceKey.create(Registries.RECIPE, Backinplace.id("example_item")))
				.isPresent();
		helper.assertTrue(hasRecipe, "example_item recipe must be loaded");
		helper.succeed();
	}
}
