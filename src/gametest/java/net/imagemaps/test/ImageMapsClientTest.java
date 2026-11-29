package net.imagemaps.test;

import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.imagemaps.ImageMaps;
import net.imagemaps.PlacerItem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.phys.AABB;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Joins a dedicated server running the mod and does what a player would: makes a placer with the command, right-clicks
 * a wall, a floor and a ceiling, and tries an image that does not fit. The screenshots show the result.
 */
public class ImageMapsClientTest implements FabricClientGameTest {
    private static final int Y = 100;
    private static final List<String> CHAT = new CopyOnWriteArrayList<>();

    @Override
    public void runTest(ClientGameTestContext context) {
        writeTestImage();
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) CHAT.add(message.getString());
        });
        try (TestDedicatedServerContext server = context.worldBuilder().createServer()) {
            try (TestServerConnection connection = server.connect()) {
                context.waitFor(mc -> mc.player != null && mc.level != null, 20 * 60);
                String name = context.computeOnClient(mc -> mc.player.getGameProfile().getName());
                server.runCommand("op " + name);
                server.runCommand("gamemode creative " + name);
                server.runCommand("gamerule doDaylightCycle false");
                server.runCommand("time set noon");
                server.runCommand("tp " + name + " 5 " + (Y + 2) + " 5");
                context.waitTicks(40);
                // Wall at z=10 (x -2..7), floor at y=100 and ceiling at y=106 further east
                server.runCommand(String.format(Locale.ROOT, "fill -4 %d 10 7 %d 10 minecraft:stone", Y + 1, Y + 5));
                server.runCommand(String.format(Locale.ROOT, "fill -4 %d -2 30 %d 9 minecraft:smooth_stone", Y, Y));
                server.runCommand(String.format(Locale.ROOT, "fill 18 %d -2 30 %d 6 minecraft:oak_planks", Y + 6, Y + 6));
                server.runCommand(String.format(Locale.ROOT, "fill -4 %d -2 30 %d 9 minecraft:air", Y + 1, Y + 5));
                server.runCommand(String.format(Locale.ROOT, "fill -4 %d 10 7 %d 10 minecraft:stone", Y + 1, Y + 5));
                context.waitTicks(20);

                command(context, "clear");
                command(context, "imagemap create 2x2 test_pattern.png");
                context.waitFor(mc -> PlacerItem.read(mc.player.getInventory().getItem(0)) != null, 20 * 30);
                context.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));

                // Wall: look straight at the north face of (4, Y+4, 10), the top-left corner
                use(context, server, name, 4.5, Y + 4.5 - 1.62, 7.5, 0, 0);
                // Floor: standing south of (11, Y, 1), facing north, looking down at its top face
                use(context, server, name, 11.5, Y + 1, 4.5, 180, look(1.62, 3.0));
                // Ceiling: below (21, Y+6, 1), facing north, looking up at its bottom face
                use(context, server, name, 21.5, Y + 1, 4.5, 180, -look(Y + 6 - (Y + 1 + 1.62), 3.0));
                // The same facing east, which turns the maps in their frames
                use(context, server, name, 25.5, Y + 1, 4.5, -90, look(1.62, 3.0));
                use(context, server, name, 19.5, Y + 1, 4.5, -90, -look(Y + 6 - (Y + 1 + 1.62), 3.0));

                int placed = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(ItemFrame.class, new AABB(-10, Y - 5, -10, 40, Y + 10, 20)).size());
                if (placed != 20) throw new AssertionError("Expected 20 frames from five 2x2 placements, found " + placed);

                context.runOnClient(mc -> mc.options.hideGui = true);
                shot(context, server, name, "wall", 4.0, Y + 4.0 - 1.62, 6.5, 0, 0);
                shot(context, server, name, "floor", 12.0, Y + 1, 5.0, 180, 30);
                shot(context, server, name, "ceiling", 22.0, Y + 1, 4.0, 180, -55);
                shot(context, server, name, "floor_east", 25.0, Y + 1, 5.0, -90, 30);
                shot(context, server, name, "ceiling_east", 21.0, Y + 1, 5.0, -90, -55);
                context.runOnClient(mc -> mc.options.hideGui = false);

                // A 3x3 image whose right side would run off the west end of the wall: warning, nothing placed
                command(context, "clear");
                command(context, "imagemap create 3x3 test_pattern.png");
                context.waitFor(mc -> PlacerItem.read(mc.player.getInventory().getItem(0)) != null, 20 * 30);
                use(context, server, name, -2.5, Y + 4.5 - 1.62, 7.5, 0, 0);
                int after = server.computeOnServer(s -> s.overworld().getEntitiesOfClass(ItemFrame.class, new AABB(-10, Y - 5, -10, 40, Y + 10, 20)).size());
                if (after != 20) throw new AssertionError("A placement without room must not add frames, now " + after);
                boolean warned = CHAT.stream().anyMatch(s -> s.contains("Not enough room"));
                if (!warned) throw new AssertionError("No warning in chat");
                context.waitTicks(10);
                context.takeScreenshot("imagemaps_no_room_warning");
            }
        }
    }

    private static float look(double down, double horizontal) {
        return (float) Math.toDegrees(Math.atan2(down, horizontal));
    }

    private static void command(ClientGameTestContext context, String command) {
        context.runOnClient(mc -> mc.player.connection.sendCommand(command));
        context.waitTicks(5);
    }

    private static void use(ClientGameTestContext context, TestDedicatedServerContext server, String name, double x, double y, double z, float yaw, float pitch) {
        server.runCommand(String.format(Locale.ROOT, "tp %s %.3f %.3f %.3f %.2f %.2f", name, x, y, z, yaw, pitch));
        context.waitTicks(20);
        context.getInput().pressKey(options -> options.keyUse);
        context.waitTicks(20);
    }

    private static void shot(ClientGameTestContext context, TestDedicatedServerContext server, String name, String shot, double x, double y, double z, float yaw, float pitch) {
        server.runCommand(String.format(Locale.ROOT, "tp %s %.3f %.3f %.3f %.2f %.2f", name, x, y, z, yaw, pitch));
        context.waitTicks(40);
        context.takeScreenshot("imagemaps_" + shot);
    }

    /** 256x256: four coloured quadrants labelled with where they belong, and an arrow pointing up. */
    private static void writeTestImage() {
        BufferedImage img = new BufferedImage(256, 256, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Color[] colors = {new Color(0xD03030), new Color(0x30A040), new Color(0x3050D0), new Color(0xE0C020)};
        String[] labels = {"TL", "TR", "BL", "BR"};
        for (int i = 0; i < 4; i++) {
            int x = (i % 2) * 128, y = (i / 2) * 128;
            g.setColor(colors[i]);
            g.fillRect(x, y, 128, 128);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 56));
            g.drawString(labels[i], x + 24, y + 86);
        }
        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke(10));
        g.drawLine(128, 230, 128, 40);
        g.fillPolygon(new int[]{128, 100, 156}, new int[]{14, 56, 56}, 3);
        g.dispose();
        try {
            Path dir = ImageMaps.imagesDir();
            Files.createDirectories(dir);
            ImageIO.write(img, "png", dir.resolve("test_pattern.png").toFile());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
