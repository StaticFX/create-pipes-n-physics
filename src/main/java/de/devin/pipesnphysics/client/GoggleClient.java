package de.devin.pipesnphysics.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.inventory.InventoryMenu;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.HashMap;
import java.util.Map;

/**
 * The client-only half of the goggle text: text widths and fluid colours. Kept apart from GoggleText
 * so the block entity mixins that call it carry no client types.
 */
public final class GoggleClient {
    private static final Map<String, Integer> FLUID_COLORS = new HashMap<>();

    private GoggleClient() {}

    public static int width(String text) {
        return Minecraft.getInstance().font.width(text);
    }

    /** The fluid's average texture colour times its tint, lifted so it reads on the dark overlay. */
    public static int fluidColor(FluidStack fluid) {
        IClientFluidTypeExtensions ext = IClientFluidTypeExtensions.of(fluid.getFluid());
        TextureAtlasSprite sprite = Minecraft.getInstance()
                .getTextureAtlas(InventoryMenu.BLOCK_ATLAS)
                .apply(ext.getStillTexture(fluid));
        int tint = ext.getTintColor(fluid);
        return FLUID_COLORS.computeIfAbsent(sprite.contents().name() + "#" + tint,
                key -> readable(multiply(average(sprite.contents()), tint)));
    }

    private static int average(SpriteContents contents) {
        NativeImage image = contents.getOriginalImage();
        long r = 0, g = 0, b = 0, n = 0;
        for (int y = 0; y < contents.height(); y++) {
            for (int x = 0; x < contents.width(); x++) {
                int abgr = image.getPixelRGBA(x, y);
                if ((abgr >>> 24) == 0) continue;
                r += abgr & 0xFF;
                g += (abgr >> 8) & 0xFF;
                b += (abgr >> 16) & 0xFF;
                n++;
            }
        }
        if (n == 0) return 0xFFFFFF;
        return (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
    }

    private static int multiply(int rgb, int tint) {
        int r = ((rgb >> 16) & 0xFF) * ((tint >> 16) & 0xFF) / 255;
        int g = ((rgb >> 8) & 0xFF) * ((tint >> 8) & 0xFF) / 255;
        int b = (rgb & 0xFF) * (tint & 0xFF) / 255;
        return r << 16 | g << 8 | b;
    }

    /** Blends a dark colour toward white until its brightest channel reaches 160. */
    private static int readable(int rgb) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        if (max >= 160) return rgb;
        float t = (160 - max) / (float) (255 - max);
        r += Math.round((255 - r) * t);
        g += Math.round((255 - g) * t);
        b += Math.round((255 - b) * t);
        return r << 16 | g << 8 | b;
    }
}
