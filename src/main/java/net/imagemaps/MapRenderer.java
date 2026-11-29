package net.imagemaps;

import net.minecraft.world.level.material.MapColor;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/** Scales an image onto a grid of maps and converts it to map colours. Thread safe, runs off the server thread. */
public final class MapRenderer {
    public static final int TILE = 128;

    private static final int[] PALETTE_RGB;
    private static final byte[] PALETTE_ID;
    /** Nearest palette entry for each colour at 6 bits per channel, filled lazily (-1 = not yet known). */
    private static final short[] NEAREST = new short[1 << 18];

    static {
        int[] rgb = new int[256];
        byte[] ids = new byte[256];
        int n = 0;
        for (int packed = 4; packed < 256; packed++) {
            if (MapColor.byId(packed >> 2) == MapColor.NONE) continue;
            rgb[n] = MapColor.getColorFromPackedId(packed) & 0xFFFFFF;
            ids[n] = (byte) packed;
            n++;
        }
        PALETTE_RGB = Arrays.copyOf(rgb, n);
        PALETTE_ID = Arrays.copyOf(ids, n);
        Arrays.fill(NEAREST, (short) -1);
    }

    private MapRenderer() {
    }

    /** Width and height in maps. */
    public record Size(int width, int height) {
    }

    /**
     * Picks the size in maps. A requested side of 0 means automatic: both automatic uses one map per 128 pixels, one
     * automatic follows the image's aspect ratio. Returns null with the reason in {@code error[0]} when out of limits.
     */
    public static Size chooseSize(int imageW, int imageH, int reqW, int reqH, ImageMapsConfig config, String[] error) {
        int w, h;
        if (reqW <= 0 && reqH <= 0) {
            w = ceilDiv(imageW, TILE);
            h = ceilDiv(imageH, TILE);
            double f = Math.min(1.0, Math.min(Math.min((double) config.maxSide / w, (double) config.maxSide / h),
                    Math.sqrt((double) config.maxTiles / (w * h))));
            w = Math.max(1, (int) Math.floor(w * f));
            h = Math.max(1, (int) Math.floor(h * f));
        } else if (reqH <= 0) {
            w = reqW;
            h = Math.max(1, (int) Math.round((double) reqW * imageH / imageW));
        } else if (reqW <= 0) {
            h = reqH;
            w = Math.max(1, (int) Math.round((double) reqH * imageW / imageH));
        } else {
            w = reqW;
            h = reqH;
        }
        if (w > config.maxSide || h > config.maxSide) {
            error[0] = "That would be " + w + "x" + h + " maps; the largest side allowed is " + config.maxSide + ".";
            return null;
        }
        if (w * h > config.maxTiles) {
            error[0] = "That would be " + (w * h) + " maps; the limit is " + config.maxTiles + ".";
            return null;
        }
        return new Size(w, h);
    }

    /** Map colours for each tile, row by row from the top left: {@code tiles[row * width + column][x + y * 128]}. */
    public static byte[][] render(BufferedImage source, Size size, ImageMapsConfig config) {
        int pw = size.width() * TILE, ph = size.height() * TILE;
        BufferedImage canvas = scale(source, pw, ph, config.scaleMode);
        int[] argb = canvas.getRGB(0, 0, pw, ph, null, 0, pw);
        byte[] colors = quantize(argb, pw, ph, config.dither);

        byte[][] tiles = new byte[size.width() * size.height()][TILE * TILE];
        for (int row = 0; row < size.height(); row++) {
            for (int col = 0; col < size.width(); col++) {
                byte[] tile = tiles[row * size.width() + col];
                for (int y = 0; y < TILE; y++)
                    System.arraycopy(colors, (row * TILE + y) * pw + col * TILE, tile, y * TILE, TILE);
            }
        }
        return tiles;
    }

    private static BufferedImage scale(BufferedImage source, int pw, int ph, String mode) {
        int sw = source.getWidth(), sh = source.getHeight();
        int dw = pw, dh = ph, dx = 0, dy = 0;
        if (!mode.equals("stretch")) {
            double s = mode.equals("fill") ? Math.max((double) pw / sw, (double) ph / sh) : Math.min((double) pw / sw, (double) ph / sh);
            dw = Math.max(1, (int) Math.round(sw * s));
            dh = Math.max(1, (int) Math.round(sh * s));
            dx = (pw - dw) / 2;
            dy = (ph - dh) / 2;
        }
        BufferedImage img = toArgb(source);
        // Halve in steps first: one big bicubic step would skip most source pixels and alias
        while (img.getWidth() / 2 >= dw && img.getHeight() / 2 >= dh) img = draw(img, img.getWidth() / 2, img.getHeight() / 2);
        BufferedImage out = new BufferedImage(pw, ph, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        hints(g);
        g.drawImage(img, dx, dy, dw, dh, null);
        g.dispose();
        return out;
    }

    private static BufferedImage toArgb(BufferedImage source) {
        if (source.getType() == BufferedImage.TYPE_INT_ARGB) return source;
        BufferedImage copy = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        g.drawImage(source, 0, 0, null);
        g.dispose();
        return copy;
    }

    private static BufferedImage draw(BufferedImage img, int w, int h) {
        BufferedImage out = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        hints(g);
        g.drawImage(img, 0, 0, out.getWidth(), out.getHeight(), null);
        g.dispose();
        return out;
    }

    private static void hints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    }

    /** Converts to map colour ids, transparent pixels to 0, with optional Floyd-Steinberg dithering. */
    static byte[] quantize(int[] argb, int w, int h, boolean dither) {
        byte[] out = new byte[w * h];
        float[] err = dither ? new float[(w + 2) * 3 * 2] : null; // two rows of error, padded by one pixel each side
        for (int y = 0; y < h; y++) {
            int cur = (y & 1) * (w + 2) * 3, next = ((y + 1) & 1) * (w + 2) * 3;
            if (dither) Arrays.fill(err, next, next + (w + 2) * 3, 0f);
            for (int x = 0; x < w; x++) {
                int p = argb[y * w + x];
                if ((p >>> 24) < 128) {
                    out[y * w + x] = 0;
                    continue;
                }
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
                if (dither) {
                    int e = cur + (x + 1) * 3;
                    r = clamp(Math.round(r + err[e]));
                    g = clamp(Math.round(g + err[e + 1]));
                    b = clamp(Math.round(b + err[e + 2]));
                }
                int idx = nearest(r, g, b);
                out[y * w + x] = PALETTE_ID[idx];
                if (dither) {
                    int c = PALETTE_RGB[idx];
                    float er = r - ((c >> 16) & 0xFF), eg = g - ((c >> 8) & 0xFF), eb = b - (c & 0xFF);
                    spread(err, cur + (x + 2) * 3, er, eg, eb, 7f / 16);
                    spread(err, next + x * 3, er, eg, eb, 3f / 16);
                    spread(err, next + (x + 1) * 3, er, eg, eb, 5f / 16);
                    spread(err, next + (x + 2) * 3, er, eg, eb, 1f / 16);
                }
            }
        }
        return out;
    }

    private static void spread(float[] err, int i, float r, float g, float b, float f) {
        err[i] += r * f;
        err[i + 1] += g * f;
        err[i + 2] += b * f;
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : Math.min(255, v);
    }

    private static int nearest(int r, int g, int b) {
        int key = (r >> 2) << 12 | (g >> 2) << 6 | (b >> 2);
        short cached = NEAREST[key];
        if (cached >= 0) return cached;
        int best = 0;
        long bestDist = Long.MAX_VALUE;
        for (int i = 0; i < PALETTE_RGB.length; i++) {
            int c = PALETTE_RGB[i];
            int dr = r - ((c >> 16) & 0xFF), dg = g - ((c >> 8) & 0xFF), db = b - (c & 0xFF);
            int rmean = (r + ((c >> 16) & 0xFF)) / 2;
            // "Redmean" weighting, a cheap approximation of perceived colour distance
            long dist = (long) (512 + rmean) * dr * dr + 1024L * dg * dg + (long) (767 - rmean) * db * db;
            if (dist < bestDist) {
                bestDist = dist;
                best = i;
            }
        }
        NEAREST[key] = (short) best;
        return best;
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
    }
}
