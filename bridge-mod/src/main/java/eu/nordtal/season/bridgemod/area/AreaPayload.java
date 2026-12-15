package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.areaprotocol.AreaProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Raw byte payload carrying {@link AreaProtocol} frames over {@code nordtal:areas}. */
public final class AreaPayload implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<AreaPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.parse(AreaProtocol.CHANNEL));

    public static final StreamCodec<FriendlyByteBuf, AreaPayload> CODEC =
            StreamCodec.of((buf, payload) -> buf.writeBytes(payload.data), buf -> {
                final byte[] bytes = new byte[buf.readableBytes()];
                buf.readBytes(bytes);
                return new AreaPayload(bytes);
            });

    private final byte[] data;

    public AreaPayload(final byte[] data) {
        this.data = data.clone();
    }

    public byte[] data() {
        return data.clone();
    }

    @Override
    public Type<AreaPayload> type() {
        return TYPE;
    }
}
