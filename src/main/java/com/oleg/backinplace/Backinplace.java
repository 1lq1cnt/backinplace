package com.oleg.backinplace;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

public class Backinplace implements ModInitializer {
	public static final String MOD_ID = "backinplace";

	@Override
	public void onInitialize() {
		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
				dispatcher.register(Commands.literal(MOD_ID)
						.then(Commands.literal("clear").executes(ctx -> {
							ServerPlayer player = ctx.getSource().getPlayerOrException();
							long now = ctx.getSource().getServer().overworld().getGameTime();
							boolean cleared = SlotMemoryData.get(ctx.getSource().getServer()).clear(player.getUUID(), now);
							ctx.getSource().sendSuccess(() -> Component.literal(
									cleared ? "Cleared saved death slot layout." : "No active death slot layout to clear."
							), false);
							return cleared ? 1 : 0;
						})))
		);
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
