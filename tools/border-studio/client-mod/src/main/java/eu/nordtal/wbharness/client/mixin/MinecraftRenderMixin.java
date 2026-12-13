package eu.nordtal.wbharness.client.mixin;

import eu.nordtal.wbharness.client.WbClientController;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MinecraftRenderMixin {
    @Inject(method = "renderFrame(Z)V", at = @At("RETURN"))
    private void wb$afterRenderFrame(final boolean renderLevel, final CallbackInfo ci) {
        WbClientController.onFrameEnd((Minecraft) (Object) this);
    }
}
