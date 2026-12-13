package eu.nordtal.wbharness.client;

import net.fabricmc.api.ClientModInitializer;

public final class WbClientMod implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        final int port = Integer.parseInt(System.getProperty("wb.controlPort", "29421"));
        WbClientController.start(port);
    }
}
