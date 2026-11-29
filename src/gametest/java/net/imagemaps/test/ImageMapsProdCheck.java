package net.imagemaps.test;

import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.imagemaps.ImageLoader;
import net.imagemaps.ImageMapCommand;
import net.imagemaps.ImageMaps;
import net.imagemaps.ImageMapsConfig;
import net.imagemaps.MapRenderer;
import net.imagemaps.Placement;
import net.imagemaps.PlacerItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.GlowItemFrame;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * With -Dimagemaps.prodcheck=true: on a production dedicated server (remapped jars, real launcher) loads an image from
 * the images folder, makes the maps, hangs them on a wall with a fake player, checks the no-room case, writes
 * imagemaps-prodcheck.txt and stops the server.
 */
public class ImageMapsProdCheck implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        if (!Boolean.getBoolean("imagemaps.prodcheck")) return;
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            String result;
            try {
                result = "PASS " + check(server);
            } catch (Throwable t) {
                ImageMaps.LOGGER.error("Production check failed", t);
                result = "FAIL " + t;
            }
            try {
                Files.writeString(Path.of("imagemaps-prodcheck.txt"), result);
            } catch (Exception e) {
                ImageMaps.LOGGER.error("Could not write report", e);
            }
            server.halt(false);
        });
    }

    private static void require(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static String check(MinecraftServer server) throws Exception {
        ServerLevel level = server.overworld();
        BufferedImage img = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 300; x++) for (int y = 0; y < 200; y++) img.setRGB(x, y, (x * 255 / 300) << 16 | (y * 255 / 200) << 8 | 0x40);
        Files.createDirectories(ImageMaps.imagesDir());
        ImageIO.write(img, "png", ImageMaps.imagesDir().resolve("prodcheck.png").toFile());

        ImageMapsConfig config = new ImageMapsConfig();
        config.glowFrames = true;
        config.fixedFrames = true;
        BufferedImage loaded = ImageLoader.load("prodcheck.png", ImageMaps.imagesDir(), config);
        String[] err = new String[1];
        MapRenderer.Size size = MapRenderer.chooseSize(loaded.getWidth(), loaded.getHeight(), 3, 0, config, err);
        require(size != null && size.width() == 3 && size.height() == 2, "size " + size);
        PlacerItem.ImageData data = ImageMapCommand.createMaps(level, "prodcheck.png", size, MapRenderer.render(loaded, size, config));
        ItemStack placer = PlacerItem.create(data);
        require(PlacerItem.read(placer) != null, "placer round trip");

        BlockPos base = new BlockPos(0, 120, 0);
        level.getChunk(base);
        for (int x = -1; x <= 4; x++) for (int y = -1; y <= 3; y++) level.setBlockAndUpdate(base.offset(x, y, 1), Blocks.STONE.defaultBlockState());
        FakePlayer player = FakePlayer.get(level);
        player.setGameMode(GameType.SURVIVAL);
        player.setYRot(0);

        // Off the west end of the wall: no room, nothing placed
        Placement.Outcome none = Placement.place(level, player, placer, data, base.offset(0, 2, 1), Direction.NORTH, config);
        AABB box = new AABB(base).inflate(8);
        require(none == Placement.Outcome.NO_ROOM && level.getEntitiesOfClass(ItemFrame.class, box).isEmpty(), "no-room case");

        Placement.Outcome outcome = Placement.place(level, player, placer, data, base.offset(3, 2, 1), Direction.NORTH, config);
        require(outcome == Placement.Outcome.PLACED, "placement");
        List<ItemFrame> frames = level.getEntitiesOfClass(ItemFrame.class, box);
        require(frames.size() == 6, "frames " + frames.size());
        for (ItemFrame f : frames) {
            require(f instanceof GlowItemFrame && f.fixed && f.isInvisible() && f.getItem().has(DataComponents.MAP_ID), "frame state " + f);
        }
        require(placer.isEmpty(), "survival placer used up");
        require(level.getMapData(data.mapAt(2, 1)).locked, "maps locked");
        return "placed " + frames.size() + " frames of a " + size.width() + "x" + size.height() + " image";
    }
}
