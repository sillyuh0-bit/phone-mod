package dev.phonemod.phone.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.pip.GuiEntityRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

import java.util.List;

/**
 * The phone's own GUI renderer. Since 26.1 the game's GUI is gathered before the frame is drawn, so the
 * phone can't borrow the game's GUI state (that would wipe the HUD): it keeps its own state and renderer.
 */
public final class PhoneGui {
    private static GuiRenderState state;
    private static GuiRenderer renderer;

    private PhoneGui() {}

    public static GuiRenderState state() {
        if (state == null) state = new GuiRenderState();
        return state;
    }

    public static GuiRenderer renderer(GameRenderer gr) {
        if (renderer == null) {
            Minecraft mc = Minecraft.getInstance();
            var buffers = mc.renderBuffers().bufferSource();
            renderer = new GuiRenderer(state(), buffers, gr.getSubmitNodeStorage(), gr.getFeatureRenderDispatcher(),
                List.of(new GuiEntityRenderer(buffers, mc.getEntityRenderDispatcher())));
        }
        return renderer;
    }
}
