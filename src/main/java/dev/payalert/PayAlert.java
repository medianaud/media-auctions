package dev.payalert;

import dev.payalert.ui.MediaMenu;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.lwjgl.glfw.GLFW;

public class PayAlert implements ClientModInitializer {

    private boolean wasPressed = false;

    @Override
    public void onInitializeClient() {

        ClientTickEvents.END_CLIENT_TICK.register(client -> {

            boolean pressed = GLFW.glfwGetKey(
                client.getWindow().handle(),
                GLFW.GLFW_KEY_RIGHT_SHIFT
            ) == GLFW.GLFW_PRESS;

            if (pressed && !wasPressed) {
                if (client.screen instanceof MediaMenu) {
                    client.setScreen(null);
                } else if (client.screen == null
                        && client.player != null) {
                    client.setScreen(new MediaMenu());
                }
            }

            wasPressed = pressed;
        });
    }
}
