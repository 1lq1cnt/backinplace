package com.oleg.backinplace;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Backinplace implements ModInitializer {
	public static final String MOD_ID = "backinplace";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
				dispatcher.register(Commands.literal(MOD_ID)
						.then(Commands.literal("clear").executes(ctx -> {
							ServerPlayer player = ctx.getSource().getPlayerOrException();
							boolean cleared = SlotMemoryData.get(ctx.getSource().getServer()).clear(player.getUUID());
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
