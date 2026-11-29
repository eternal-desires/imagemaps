package net.imagemaps;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ImageMaps implements ModInitializer {
    public static final String MOD_ID = "imagemaps";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static ImageMapsConfig config = new ImageMapsConfig();

    public static Path dir() {
        return FabricLoader.getInstance().getConfigDir().resolve(MOD_ID);
    }

    public static Path imagesDir() {
        return dir().resolve("images");
    }

    public static ImageMapsConfig config() {
        return config;
    }

    public static void reloadConfig() {
        config = ImageMapsConfig.load(dir().resolve("config.json"));
        try {
            Files.createDirectories(imagesDir());
        } catch (IOException e) {
            LOGGER.warn("Could not create {}", imagesDir(), e);
        }
    }

    @Override
    public void onInitialize() {
        reloadConfig();
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> ImageMapCommand.register(dispatcher));

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            ItemStack stack = player.getItemInHand(hand);
            PlacerItem.ImageData image = PlacerItem.read(stack);
            if (image == null || player.isSpectator()) return InteractionResult.PASS;
            // Everything happens on the server; a modded client just sends the click on as usual
            if (!(player instanceof ServerPlayer serverPlayer) || !(level instanceof ServerLevel serverLevel)) return InteractionResult.PASS;
            Placement.Outcome outcome = Placement.place(serverLevel, serverPlayer, stack, image, hit.getBlockPos(), hit.getDirection(), config);
            return outcome == Placement.Outcome.PLACED ? InteractionResult.SUCCESS : InteractionResult.FAIL;
        });

        // Putting the placer into an existing frame would only show its top-left tile
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!(entity instanceof ItemFrame) || PlacerItem.read(player.getItemInHand(hand)) == null) return InteractionResult.PASS;
            if (player instanceof ServerPlayer serverPlayer)
                serverPlayer.sendSystemMessage(Component.literal("Right-click the block where the top-left corner goes; the frames are placed for you.")
                        .withStyle(ChatFormatting.YELLOW));
            return InteractionResult.FAIL;
        });
    }
}
